# ADR 0001 — Separar validación y procesamiento de negocio en dos microservicios

- **Estado:** aceptada
- **Contexto del examen:** DSY1107 EP5 §3.3 (la separación se evalúa; dos servicios desplegables, no dos clases)

## Contexto

El laboratorio anterior resolvía todo en un solo Kafka Streams: validar, deduplicar, clasificar tardíos y agregar
(`app/app`). Funcionaba, pero cualquier cambio —una regla de formato nueva, un descuento, otra ventana— obligaba a
desplegar y probar el conjunto, y el estado (dedupe, ventanas) y la validación (sin estado) escalaban y fallaban juntos.

## Decisión

Dos servicios con una responsabilidad cada uno, comunicados solo por Kafka:

| | `ms-validador` (procesador 1) | `ms-negocio` (procesador 2) |
| --- | --- | --- |
| Pregunta que responde | ¿El mensaje cumple el **contrato**? | ¿Qué hacemos con esta venta **válida**? |
| Hace | JSON/esquema, campos y tipos, `eventTime`, cantidad/precio positivos, total coherente; normaliza | Idempotencia por `eventId`, regla de monto, total final, `eventTime`/ventana/gracia, agregados |
| No hace | Deduplicar, agregar, decidir negocio | Validar estructura (confía en el contrato) |
| Estado | Ninguno | Dedupe, tiempo observado y ventana (changelogs RF 2) |
| Entrada → salida | `ventas-raw` → `ventas-validadas` · `ventas-raw-dlq` + `ventas-rechazadas` | `ventas-validadas` → `ventas-procesadas` · `ventas-agregadas` · `ventas-tardias` · DLQ/`ventas-rechazadas` |
| Código | `services/ms-validador` | `services/ms-negocio` |

El contrato entre ambos es `ventas-validadas` (`Sale` v1 normalizado, timestamp = `eventTime`); ver
[contrato-eventos.md](../contrato-eventos.md). El BFF no participa: orquesta vistas y no calcula ventas.

## Por qué este límite

- **Cambian por motivos distintos.** El esquema cambia cuando cambia el origen; las reglas de negocio, cuando cambia el
  negocio. Cada uno se prueba y se despliega sin tocar al otro (15 pruebas: 8 + 7, cada una sin brokers).
- **Escalan distinto.** El validador no tiene estado: se escala y reinicia sin restauración. El de negocio restaura
  stores desde changelog; sus réplicas deben moverse con cuidado.
- **Los fallos se aíslan.** Un mensaje basura nunca llega al servicio con estado ni a la ventana; queda en la DLQ con
  su origen exacto. Si `ms-negocio` cae, `ms-validador` sigue validando y `ventas-validadas` acumula lag sin perder datos.
- **Reprocesamiento acotado.** Cambiar una regla de negocio permite reprocesar desde `ventas-validadas` sin revalidar.

## Consecuencias y costo (se declara a propósito)

- Dos tópicos más (`ventas-validadas`, `ventas-rechazadas`), dos imágenes, dos grupos de consumo y más lag que vigilar.
- Un hop más de red/escritura (latencia y almacenamiento) por cada venta.
- El contrato `Sale` está duplicado en ambos servicios (sin librería compartida, para mantenerlos desplegables por
  separado): un cambio de esquema exige actualizar `docs/contrato-eventos.md` y las dos copias.
- Un duplicado se detecta en el segundo servicio, no en el primero: el validador deja pasar repeticiones válidas
  (hay una prueba que lo fija).

## Alternativas descartadas

1. **Un solo servicio con dos clases** (estado anterior): no es separación desplegable; el examen la evalúa explícitamente.
2. **Validar en el BFF/CRUD:** el BFF absorbería dominio de procesamiento, lo que el encargo prohíbe, y la validación
   dejaría de cubrir otros productores de `ventas-raw`.
3. **Dedupe en el validador:** mezcla un servicio sin estado con uno con estado y agrega acoplamiento temporal.
