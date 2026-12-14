# Límites del clúster Swarm y de la arquitectura (SW-06)

## Un solo manager es un punto único de falla

El estado del clúster vive en el manager (Raft). Si cae:

- las tareas que ya corren en los workers **siguen funcionando** y atendiendo tráfico;
- **no** se puede desplegar, escalar, drenar ni reprogramar una tarea que muera;
- un worker nuevo del ASG no puede unirse: su hook termina en `ABANDON`.

**Por qué no sirven 2 managers:** Raft necesita mayoría. Con 2 managers la mayoría es 2, así que perder cualquiera
deja el clúster sin control: no se tolera ninguna caída y hay el doble de piezas que pueden fallar. En producción se
usan **3 managers** (tolera 1) o **5** (tolera 2), en AZ distintas y sin ejecutar cargas.

## Autoscaling

- El ASG agrega o quita **máquinas**, no réplicas: Swarm no tiene autoescalador de tareas.
- Un worker nuevo **no recibe tareas existentes** solo por aparecer. Se redistribuyen con
  `docker service update --force <servicio>` o al escalar (`docker service scale`).
- Al bajar, el worker se drena antes de terminar (hook + SSM en el manager). Si el drenaje tarda más que el hook
  (900 s), la instancia se termina igual (`default_result = CONTINUE`).

## Estado y datos

- Los volúmenes locales **no se replican** entre nodos. Por eso PostgreSQL está en RDS y los procesadores no usan
  volumen: al moverse restauran su estado desde los tópicos *changelog* (verificado en
  [stack-local.txt](../infra/evidencias/stack-local.txt)). Restaurar tarda más cuanto más estado haya.
- `ms-negocio` se actualiza con `stop-first`: hay menos capacidad durante el reemplazo; el lag sube y luego baja.

## Kafka

- Escalar procesadores **no** agrega brokers ni réplicas: siguen 2 brokers y RF=2. El paralelismo máximo es el número
  de particiones (4).
- `min.insync.replicas=1`: con un broker caído se sigue escribiendo, sin copia de respaldo mientras dure.
- Un solo ZooKeeper (en kafka-01): si cae, no se eligen líderes nuevos.
- **Hallazgo abierto:** en 2 de 9 caídas de un broker (local), `ms-negocio` quedó detenido hasta que el broker volvió,
  sin pérdida ni duplicados. El healthcheck de `stack.yml` no lo detecta. Ver
  [09-caida-broker-estancamiento.txt](../services/evidencias/09-caida-broker-estancamiento.txt).

## Otros

- Un solo NAT: si cae su AZ, las subredes privadas pierden salida a Internet.
- RDS en una sola AZ (`multi_az = false`) por costo; hay backups automáticos de 7 días.
- La clave de RDS en Secrets Manager **rota cada 7 días**. El secreto de Docker es fijo: tras una rotación hay que
  ejecutar `desplegar.ps1` otra vez (crea un secreto nuevo y actualiza el CRUD).
