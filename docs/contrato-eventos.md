# Contrato de eventos y estados de venta (v1)

Fuente de verdad de los mensajes entre el MS CRUD, `ms-validador` (procesador 1) y `ms-negocio` (procesador 2).
Cada servicio mantiene su propia copia de los records Java (son desplegables independientes; no comparten librería),
así que **cualquier cambio de campos se hace aquí primero** y se sube `schemaVersion`.

## Flujo y tópicos

```
MS CRUD (Outbox) ─▶ ventas-raw ─▶ ms-validador ─┬─ válida ─▶ ventas-validadas ─▶ ms-negocio ─┬─▶ ventas-procesadas ─▶ MS CRUD (PROCESSED)
                                                │                                           ├─▶ ventas-agregadas
                                                │                                           ├─▶ ventas-tardias
                                                ├─ inválida ─▶ ventas-raw-dlq  (evidencia)  ├─ regla ─▶ ventas-rechazadas ─▶ MS CRUD (REJECTED)
                                                └─ inválida ─▶ ventas-rechazadas            └─ duplicado ─▶ ventas-raw-dlq (solo evidencia)
```

| Tópico | Productor | Consumidor | Clave | Part. | RF | Retención | Por qué |
| --- | --- | --- | --- | ---: | ---: | --- | --- |
| `ventas-raw` | publicador Outbox del MS CRUD | `ms-validador` | `customerId` | 4 | 2 | 7 d | Paralelismo de hasta 4 instancias; un reenvío del mismo cliente cae en la misma partición. |
| `ventas-validadas` | `ms-validador` | `ms-negocio` | `customerId` | 4 | 2 | 7 d | Mismas particiones y clave que la entrada: el dedupe por `eventId` vive en la tarea de su partición. |
| `ventas-procesadas` | `ms-negocio` | MS CRUD | `eventId` | 4 | 2 | 7 d | Resultado final por venta; el CRUD actualiza su fila por `eventId` (idempotente). |
| `ventas-rechazadas` | `ms-validador`, `ms-negocio` | MS CRUD | `customerId` (MS1) · `eventId` (MS2) | 2 | 2 | 14 d | Bajo volumen. Correlacionable por `eventId`. |
| `ventas-raw-dlq` | `ms-validador`, `ms-negocio` | operación (manual) | clave original | 4 | 2 | 14 d | Evidencia: valor original, origen y motivo. Más retención para inspeccionar y reinyectar. |
| `ventas-agregadas` | `ms-negocio` | panel / métricas | `store` | 2 | 2 | 7 d | Un registro por tienda y minuto. |
| `ventas-tardias` | `ms-negocio` | operación (manual) | `store` | 2 | 2 | 14 d | Ventas válidas fuera de gracia; no están en el agregado. |

RF=2 en todos (hay dos brokers; RF=3 falla). `min.insync.replicas=1` para seguir escribiendo con un broker caído
(disponibilidad sobre durabilidad). Los tópicos internos de cada app (`ms-negocio-*-changelog`, `*-repartition`) se
crean con RF=2 por configuración de Streams. Se crean con [`services/scripts/crear-topicos.sh`](../services/scripts/crear-topicos.sh).

## Mensajes

### `Sale` v1 — `ventas-raw` y `ventas-validadas`

```json
{"eventId":"16def4d8-…","eventTime":"2026-11-23T13:15:54.111Z","store":"Paris Marina Arauco","storeFormat":"tienda",
 "city":"Viña del Mar","channel":"presencial","category":"ropa","product":"Zapatillas running","quantity":3,
 "unitPriceClp":33171,"totalClp":99513,"customerId":"cliente-0069","paymentMethod":"débito"}
```

`eventId` es el **id de correlación** de toda la traza (request → topics → fila PostgreSQL). En `ventas-validadas` el
mensaje está **normalizado** (textos sin espacios en los bordes, `eventTime` en UTC con sufijo `Z`) y su timestamp
Kafka es `eventTime`.

### `ProcessedSale` v1 — `ventas-procesadas`

`schemaVersion, eventId, correlationId (= eventId), status ("PROCESSED"), eventTime, processedAt, store, storeFormat,
city, channel, category, product, quantity, unitPriceClp, totalClp (TOTAL FINAL, 64 bits), customerId, paymentMethod,
late, windowStart, windowEnd`.

`late = true`: venta válida y procesada que llegó fuera de gracia; no entra a `ventas-agregadas`.

### `RejectionEvent` v1 — `ventas-rechazadas`

`schemaVersion, eventId, correlationId, status ("REJECTED"), stage ("VALIDACION" | "NEGOCIO"), reason, detail, key,
sourceTopic, sourcePartition, sourceOffset, rejectedAt`. No lleva el payload (está en la DLQ con la misma referencia).
`eventId` es `null` si el mensaje era ilegible (JSON cortado): el CRUD debe **expirar por tiempo** las ventas PENDING sin
resolución.

### `Rejection` (DLQ) — `ventas-raw-dlq`

`originalValue, key, sourceTopic, sourcePartition, sourceOffset, reason, detail, stage`.

| `reason` | `stage` | Origen | ¿Va a `ventas-rechazadas`? |
| --- | --- | --- | --- |
| `JSON_MALFORMADO`, `CAMPOS_INVALIDOS`, `TOTAL_INCORRECTO`, `EVENT_TIME_INVALIDO` | VALIDACION | `ms-validador` | Sí |
| `MONTO_SOBRE_LIMITE` | NEGOCIO | `ms-negocio` (regla `MAX_SALE_TOTAL_CLP`) | Sí |
| `EVENTO_DUPLICADO` | NEGOCIO | `ms-negocio` (idempotencia) | **No**: repetir un `eventId` no puede cambiar el estado de la venta original |

### `WindowResult` — `ventas-agregadas`

```json
{"store":"Tienda Escenarios","window_start":"…","window_end":"…","sales_count":3,"total_clp":7500,"avg_ticket_clp":2500}
```

## Estados de la venta y transiciones (MS CRUD)

| Desde | Evento | Hacia | Quién lo dispara |
| --- | --- | --- | --- |
| — | Checkout aceptado | `PENDING` | MS CRUD: fila + registro Outbox en **una** transacción PostgreSQL |
| `PENDING` | `ventas-procesadas` (`status=PROCESSED`) | `PROCESSED` | MS CRUD, consumidor idempotente por `eventId` |
| `PENDING` | `ventas-rechazadas` | `REJECTED` | MS CRUD, consumidor idempotente por `eventId` |
| `PENDING` | sin resolución `VENTA_EXPIRA_MIN` minutos después de **publicarse** en `ventas-raw` | `REJECTED` (motivo `EXPIRADA`, `stage` `CRUD`) | MS CRUD (cubre mensajes ilegibles sin `eventId`). Una venta que espera en el Outbox no expira |
| `PROCESSED`, `REJECTED` | cualquier evento posterior | sin cambio | Estados **terminales**: se ignoran repeticiones y eventos contradictorios |

El panel de ventas consulta `status = 'PROCESSED'` explícitamente en el CRUD; nunca lee tópicos.

El MS CRUD consume `ventas-procesadas` y `ventas-rechazadas` con el grupo `ms-crud`, `isolation.level=read_committed`
y confirma el offset después del commit en PostgreSQL. Publica en `ventas-raw` desde el Outbox con entrega **al menos
una vez** (productor idempotente, `acks=all`): un reenvío lo descarta `ms-negocio` por `eventId`. Implementación:
[services/crud](../services/crud/README.md).

## Garantías y límites

- **Entrega:** `exactly_once_v2` en ambos servicios: offsets, estado y salidas se confirman en una transacción.
- **Idempotencia:** por `eventId`, en `ms-negocio`, con un `WindowStore` persistente (RocksDB + changelog RF 2) y
  retención de 24 h (`DEDUP_RETENTION_HOURS`). Cubre reenvíos con la misma clave `customerId`; no detecta el mismo
  `eventId` con otro `customerId`, ni repeticiones tras 24 h. EOS no sustituye esto: dos envíos del origen son dos
  offsets distintos.
- **Tiempo:** `ms-negocio` usa `eventTime` del payload (extractor propio). Ventana tumbling de 60 s, gracia de 30 s;
  el tiempo observado avanza con el mayor `eventTime` por partición de `por-tienda`.
- **Compatibilidad:** campos nuevos se agregan como opcionales; un cambio incompatible sube `schemaVersion` y exige
  desplegar primero a los consumidores.
