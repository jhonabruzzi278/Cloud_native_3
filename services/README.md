# Servicios · pipeline Kafka dividido en dos microservicios

| Servicio | Responsabilidad | Entrada → salida | Pruebas |
| --- | --- | --- | --- |
| [ms-validador](ms-validador) | Valida y normaliza el contrato de venta. Sin estado. | `ventas-raw` → `ventas-validadas` · `ventas-raw-dlq` + `ventas-rechazadas` | 8 |
| [ms-negocio](ms-negocio) | Idempotencia por `eventId`, regla de monto, total final, `eventTime`/ventana/gracia. | `ventas-validadas` → `ventas-procesadas` · `ventas-agregadas` · `ventas-tardias` · DLQ/`ventas-rechazadas` | 7 |

Por qué dos servicios: [ADR 0001](../docs/adr/0001-separar-validador-y-procesador-de-negocio.md).
Mensajes, tópicos y estados: [contrato de eventos](../docs/contrato-eventos.md).

## Probar sin brokers (cada servicio)

```powershell
docker run --rm -v "${PWD}/ms-validador:/src" -v m2cache:/root/.m2 -w /src maven:3.9-eclipse-temurin-21 mvn -B -ntp test
docker run --rm -v "${PWD}/ms-negocio:/src" -v m2cache:/root/.m2 -w /src maven:3.9-eclipse-temurin-21 mvn -B -ntp test
```

## Probar de punta a punta (Kafka real: 2 brokers + ZooKeeper)

Desde esta carpeta. `up --build` solo construye cada imagen si pasan sus pruebas.

```powershell
docker compose -p dsy1107-split up -d --build
docker compose -p dsy1107-split run --rm --no-deps --use-aliases -e PRODUCER_MODE=escenarios producer
docker compose -p dsy1107-split down -v
```

El modo `escenarios` publica la secuencia controlada (4 inválidos, 1 duplicado, 1 tardío dentro de gracia y 1 fuera).
Resultado esperado y verificado, guardado en [evidencias/01-pipeline-dividido.txt](evidencias/01-pipeline-dividido.txt):

| Tópico | Registros | Qué demuestra |
| --- | ---: | --- |
| `ventas-raw` | 12 | Entrada con 4 inválidos y 1 duplicado |
| `ventas-validadas` | 8 | Pasan los válidos; el duplicado **sí** pasa (el validador no deduplica) |
| `ventas-procesadas` | 7 | 8 menos el duplicado; incluye la tardía con `late=true` |
| `ventas-rechazadas` | 4 | Los 4 inválidos, correlacionables por `eventId` (el JSON cortado va con `eventId: null`); sin el duplicado |
| `ventas-raw-dlq` | 5 | 4 inválidos (`VALIDACION`) + 1 `EVENTO_DUPLICADO` (`NEGOCIO`) |
| `ventas-agregadas` | 2 | `[T, T+60)` = 3 ventas, $7.500 · `[T+60, T+120)` = 2 ventas, $12.000 (igual que el servicio único) |
| `ventas-tardias` | 1 | Venta válida de $9.000 fuera de gracia: no suma al agregado |

Lag de ambos grupos (`ms-validador`, `ms-negocio`): 0.

## Variables

| Servicio | Variable | Defecto |
| --- | --- | --- |
| ambos | `KAFKA_BOOTSTRAP`, `GROUP_ID`, `STREAMS_STATE_DIR` | `localhost:9092`, nombre del servicio, `/tmp/kafka-streams` |
| `ms-validador` | `RAW_TOPIC`, `VALIDATED_TOPIC`, `DLQ_TOPIC`, `REJECTED_TOPIC` | `ventas-raw`, `ventas-validadas`, `ventas-raw-dlq`, `ventas-rechazadas` |
| `ms-negocio` | `VALIDATED_TOPIC`, `PROCESSED_TOPIC`, `AGG_TOPIC`, `DLQ_TOPIC`, `REJECTED_TOPIC`, `LATE_TOPIC` | `ventas-validadas`, `ventas-procesadas`, `ventas-agregadas`, `ventas-raw-dlq`, `ventas-rechazadas`, `ventas-tardias` |
| `ms-negocio` | `WINDOW_SECONDS`, `WINDOW_GRACE_SECONDS`, `DEDUP_RETENTION_HOURS`, `MAX_SALE_TOTAL_CLP` | `60`, `30`, `24`, `10000000` |

## Qué falta para cerrar el pipeline (pasos siguientes del plan)

- El generador `producer` es el del laboratorio anterior (`app/app`); lo reemplaza el publicador Outbox del MS CRUD.
- Métricas propias (contadores de procesados/rechazados/duplicados y latencia): hoy solo están las de JMX de Kafka/Streams.
- `stack.yml` de Swarm e imágenes en ECR; este `compose.yaml` es solo el entorno local.
- `app/app` (servicio único) queda como referencia del laboratorio anterior; no se despliega en la arquitectura 2026.
