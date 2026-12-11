# PostgreSQL del MS CRUD: acceso, respaldo y restauración

La base `ventas` es la fuente de verdad del estado de cada venta. Esquema y catálogo los crea Flyway al arrancar el CRUD
([migraciones](../services/crud/src/main/resources/db/migration)). Ningún otro servicio escribe en ella.

| | Local (`services/compose.yaml`) | AWS (plan, F4.4) |
| --- | --- | --- |
| Motor | `postgres:16.16-alpine` | RDS PostgreSQL 16, subred de datos (sin ruta por defecto) |
| Exposición | Sin puerto publicado | `PubliclyAccessible=false`; SG solo acepta 5432 desde el SG de Swarm |
| Contraseña | `DB_PASSWORD` de `services/.env` (no versionado) → secreto `db_password` | Secrets Manager → secreto de Swarm `db_password` |
| Cifrado | — | `StorageEncrypted=true` (KMS) |
| Respaldo | `pg_dump` manual | Copias automáticas 7 días + *snapshot* manual |

## Acceso

**Local.** Por el socket del contenedor (no hace falta contraseña dentro del contenedor):

```powershell
docker compose -p dsy1107-split exec postgres psql -U ventas -d ventas
```

**AWS.** RDS no tiene IP pública ni ruta desde Internet, y ninguna EC2 abre el puerto 22. Se entra con *port
forwarding* de SSM a través de un nodo del Swarm, que sí está autorizado en el SG de RDS:

```powershell
aws ssm start-session --target <id-instancia-swarm> `
  --document-name AWS-StartPortForwardingSessionToRemoteHost `
  --parameters "host=<endpoint-rds>,portNumber=5432,localPortNumber=15432"
# En otra terminal (la contraseña sale de Secrets Manager, no se escribe en archivos):
$env:PGPASSWORD = aws secretsmanager get-secret-value --secret-id <arn-o-nombre> --query SecretString --output text |
  ConvertFrom-Json | Select-Object -ExpandProperty password
psql -h localhost -p 15432 -U ventas -d ventas
```

Consultas útiles para la defensa:

```sql
-- Estado de las ventas
SELECT status, reason, count(*) FROM venta GROUP BY 1, 2 ORDER BY 1, 2;
-- Traza de una venta: request -> tópicos -> fila
SELECT desde, hacia, fuente, reason, topic, "partition", "offset", at FROM venta_transicion
WHERE event_id = '<eventId>' ORDER BY id;
-- Outbox atrasado (Kafka caído o lento)
SELECT count(*), min(created_at), max(attempts) FROM outbox WHERE published_at IS NULL;
```

## Respaldo

**Local.** Un volcado en formato propio de PostgreSQL (comprimido, restaurable por tablas):

```powershell
docker compose -p dsy1107-split exec -T postgres pg_dump -U ventas -d ventas -Fc -f /tmp/ventas.dump
docker compose -p dsy1107-split cp postgres:/tmp/ventas.dump .\ventas.dump
```

**AWS.**

- *Copias automáticas*: `BackupRetentionPeriod=7`. RDS guarda una copia diaria y los WAL, así que se puede restaurar a
  cualquier segundo de los últimos 7 días (*point-in-time recovery*, PITR).
- *Snapshot manual* antes de un cambio riesgoso (migración, demo). No vence solo; se borra a mano:

```powershell
aws rds create-db-snapshot --db-instance-identifier <instancia> --db-snapshot-identifier ventas-antes-de-demo
aws rds wait db-snapshot-available --db-snapshot-identifier ventas-antes-de-demo
```

`terraform destroy` borra las copias automáticas junto con la instancia. Si se quiere conservar algo entre sesiones,
el snapshot manual (o `final_snapshot_identifier`) es lo que sobrevive; el plan lo deja apagado por costo.

## Restauración

**Local.** Verificado el 2026-12-11 con el entorno de compose: se restauró el volcado en una base nueva y los conteos
por estado y el historial de Flyway coincidieron con la original.

```powershell
docker compose -p dsy1107-split exec -T postgres createdb -U ventas ventas_restaurada
docker compose -p dsy1107-split exec -T postgres pg_restore -U ventas -d ventas_restaurada --no-owner /tmp/ventas.dump
docker compose -p dsy1107-split exec -T postgres psql -U ventas -d ventas_restaurada -c "SELECT status, count(*) FROM venta GROUP BY 1"
```

**AWS.** RDS nunca restaura encima de la instancia existente: siempre crea una **instancia nueva**. Después se apunta el
CRUD a ella (variable `DB_HOST` del servicio en `stack.yml` y `docker service update`).

```powershell
# A un punto en el tiempo (dentro de los 7 días de retención)
aws rds restore-db-instance-to-point-in-time --source-db-instance-identifier <instancia> `
  --target-db-instance-identifier ventas-restaurada --restore-time 2026-12-11T15:00:00Z `
  --db-subnet-group-name <subnet-group-datos> --vpc-security-group-ids <sg-rds> --no-publicly-accessible
# Desde un snapshot manual
aws rds restore-db-instance-from-db-snapshot --db-instance-identifier ventas-restaurada `
  --db-snapshot-identifier ventas-antes-de-demo `
  --db-subnet-group-name <subnet-group-datos> --vpc-security-group-ids <sg-rds> --no-publicly-accessible
aws rds wait db-instance-available --db-instance-identifier ventas-restaurada
```

Al restaurar hay que repetir la subred de datos y el SG: si no se indican, RDS usa los de la VPC por defecto.

## Qué pasa con Kafka al restaurar

Restaurar la base a un punto anterior **no** retrocede los tópicos. Consecuencias y qué hacer:

- Filas del Outbox que vuelven a quedar con `published_at` nulo se reenvían; `ms-negocio` descarta las repetidas por
  `eventId` (24 h de retención del dedupe).
- Resultados en `ventas-procesadas`/`ventas-rechazadas` de ventas que ya no existen en la base restaurada se ignoran
  como `DESCONOCIDO` (`eventos_ignorados_total{motivo="DESCONOCIDO"}`).
- Las ventas `PENDING` cuyo resultado ya se consumió antes del punto de restauración no lo recibirán de nuevo, porque el
  offset del grupo `ms-crud` está por delante. Expiran por tiempo. Para recuperarlas se puede retroceder el grupo con
  `kafka-consumer-groups --reset-offsets --to-datetime` con el CRUD detenido; los estados terminales evitan que algo
  cambie dos veces.
