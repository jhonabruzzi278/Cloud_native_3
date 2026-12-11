#!/bin/bash
# Crea los topicos del pipeline de ventas. Idempotente. RF=2 en todos: el clúster tiene 2 brokers, RF=3 falla.
# min.insync.replicas=1 para seguir escribiendo con un broker caido (disponibilidad sobre durabilidad; ver README).
# Uso en AWS (desde un host con acceso a los brokers):  BOOTSTRAP=<broker1>:9092,<broker2>:9092 ./crear-topicos.sh
set -euo pipefail
BOOTSTRAP="${BOOTSTRAP:-kafka-1:9092,kafka-2:9092}"

DAY=86400000
crear() {  # nombre particiones retencion_ms
  kafka-topics --bootstrap-server "$BOOTSTRAP" --create --if-not-exists --topic "$1" \
    --partitions "$2" --replication-factor 2 \
    --config min.insync.replicas=1 --config retention.ms="$3"
}

# Entrada: la escribe el publicador del Outbox del MS CRUD. 4 particiones = hasta 4 instancias en paralelo.
crear ventas-raw          4 $((7 * DAY))
# Intermedio MS1 -> MS2: mismas particiones y clave (customerId) que la entrada, para que el dedupe por eventId
# viva en la misma tarea que el reenvio de una venta.
crear ventas-validadas    4 $((7 * DAY))
# Resultado final por venta (clave eventId). Lo consume el MS CRUD para marcar PROCESSED.
crear ventas-procesadas   4 $((7 * DAY))
# Rechazos correlacionables por eventId. Lo consume el MS CRUD para marcar REJECTED. Bajo volumen.
crear ventas-rechazadas   2 $((14 * DAY))
# Evidencia de invalidos y duplicados (valor original + origen + motivo). Mas retencion: se inspecciona y reinyecta.
crear ventas-raw-dlq      4 $((14 * DAY))
# Agregado por tienda y ventana: un registro por tienda y minuto.
crear ventas-agregadas    2 $((7 * DAY))
# Ventas validas que llegaron fuera de gracia (no estan en el agregado). Requieren revision.
crear ventas-tardias      2 $((14 * DAY))

echo "Topicos creados:"
kafka-topics --bootstrap-server "$BOOTSTRAP" --list
