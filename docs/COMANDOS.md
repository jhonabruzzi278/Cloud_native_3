# Comandos: levantar, probar y destruir

Todo en orden. Los comandos `powershell` se escriben en tu equipo, **desde la carpeta del repositorio**; los `bash` se
pegan en un servidor (ver [cómo entrar](#cómo-entrar-a-un-servidor)).

> **Ensayen el 14.** Las pruebas se ejecutaron el 13-12-2026, pero **no se ha repetido un despliegue completo desde
> cero** con esta versión. El día 15 empiecen al menos **1 hora antes** de ver al profesor.

## 0. Antes de empezar

- Docker Desktop abierto. AWS CLI, Terraform, Git y el complemento Session Manager instalados.
- `git status` sin cambios en `services/`: las imágenes se etiquetan con el último commit.
- Entra ID **no se vuelve a configurar** (apps `ventas-api` y `ventas-spa` en el directorio JDV Pedidos360).

Después de copiar las credenciales (paso 1), este script revisa lo anterior y dice qué falta:

```powershell
.\infra\scripts\revisar-antes.ps1
```

## 1. Credenciales del laboratorio

AWS Academy → **Start Lab** → esperar el círculo verde → **AWS Details** → **AWS CLI: Show** → copiar todo el bloque en
este archivo (si ya tenías otra cuenta ahí, guarda antes una copia):

```powershell
notepad "$env:USERPROFILE\.aws\credentials"
```

```powershell
aws sts get-caller-identity
```

Caducan en cada sesión: si un comando dice `ExpiredToken`, hay que volver a copiarlas.

## 2. Variables de Terraform

En el equipo donde ya se desplegó, `infra/terraform.tfvars` **ya existe**: comprobar solo que el número de cuenta de
`events_role_arn` sea el del comando anterior. En otro equipo, crearlo:

```hcl
aws_profile           = null
aws_region            = "us-east-1"
project_tag           = "examen"
entra_tenant_id       = "a11b5d1e-b20f-423c-bb2d-18a89aa0ace7"
entra_api_client_id   = "dfdafc63-2b7d-44ef-b5bb-9df41274cf66"
entra_spa_client_id   = "22192179-473e-4ba7-90c7-2989f3a6cc76"
instance_profile_name = "LabInstanceProfile"
events_role_arn       = "arn:aws:iam::<numero-de-cuenta>:role/LabRole"
db_storage_type       = "gp2"
enable_cloudfront     = false
cors_extra_origins    = ["http://localhost:5173"]
```

Y `services/.env`, a partir de `services/.env.example` (una clave local cualquiera en `DB_PASSWORD`, más):

```
ENTRA_TENANT_ID=a11b5d1e-b20f-423c-bb2d-18a89aa0ace7
ENTRA_API_CLIENT_ID=dfdafc63-2b7d-44ef-b5bb-9df41274cf66
ENTRA_SPA_CLIENT_ID=22192179-473e-4ba7-90c7-2989f3a6cc76
```

## 3. Levantar

**3.1 Infraestructura** (escribir `yes`; tarda varios minutos, la base de datos es lo más lento):

```powershell
terraform -chdir=infra init
```

```powershell
terraform -chdir=infra apply
```

**3.2 Imágenes**

```powershell
.\infra\scripts\publicar-imagenes.ps1
```

**3.3 Tópicos de Kafka.** En `examen-kafka-01` debe aparecer `topicos creados` (si no, esperar un minuto):

```bash
sudo grep "topicos creados" /var/log/user-data.log
```

**3.4 Desplegar la aplicación** (sin hacer commits entre 3.2 y 3.4):

```powershell
.\infra\scripts\desplegar.ps1
```

**3.5 Esperar a que esté completo.** En `examen-manager`, todo debe quedar `2/2` (y `1/1` en los de Alloy):

```bash
sudo docker service ls
```

**3.6 Comprobar red y security groups** (guarda la evidencia):

```powershell
.\infra\scripts\verificar-red.ps1
```

```powershell
.\infra\scripts\verificar-sg.ps1
```

**3.7 La app.** Corre en tu equipo contra la API de AWS (la dirección cambia en cada despliegue y el comando la toma
sola):

```powershell
$env:API_BASE = terraform -chdir=infra output -raw api_url; cd services; docker compose -p dsy1107-split --profile web up -d --build --no-deps frontend; cd ..
```

Abrir `http://localhost:5173` e iniciar sesión con la cuenta del directorio JDV Pedidos360.

Frontend publicado en AWS (se ve, pero **el login no funciona ahí**: es `http` y Entra exige `https`; el laboratorio no
permite CloudFront):

```powershell
terraform -chdir=infra output -raw frontend_url
```

## Cómo entrar a un servidor

Sin SSH: consola de AWS → **EC2 → Instances** → marcar la máquina → **Connect** → **Session Manager** → **Connect**.
Máquinas: `examen-manager`, `examen-kafka-01`, `examen-kafka-02`, `examen-monitoreo`, `examen-worker`.

## Guion de la presentación (5 a 10 minutos, individual)

| Tiempo | Bloque | Qué mostrar |
| --- | --- | --- |
| 0:00–1:00 | Arquitectura y red | [Diagrama](diagramas/01-infraestructura.svg), tablas de rutas y security groups (4.0) |
| 1:00–2:00 | Identidad y API | Login, página *Diagnóstico* (4.1) y las llamadas rechazadas (4.2) |
| 2:00–3:00 | Carrito | Venta que queda `PENDING` y no sale en el panel (4.3) |
| 3:00–5:00 | Procesamiento separado | Traza por los tres tópicos (4.4), DLQ y duplicado (4.5), logs (4.9) |
| 5:00–6:00 | PostgreSQL y panel | Estados de esa venta en la base (4.4) y el panel |
| 6:00–7:30 | Swarm | Worker nuevo, `docker node ls` y `docker service ps` (sección 5) |
| 7:30–8:30 | Kafka y monitoreo | ISR, lag, broker detenido, ventana y métricas (4.6, 4.7 y 4.9) |
| 8:30–10:00 | Defensa | [Guía de preguntas](defensa.md) y la mejora propuesta |

**El escalado no cabe en el bloque:** el segundo worker tarda unos 6 minutos. Lancen `-Paso saturar` **justo antes de
empezar a hablar**, para que esté listo al llegar al minuto 6, y ejecuten `-Paso repartir` apenas aparezca. Plan B si
falla: las capturas
[15, 16, 17 y 20](../infra/evidencias/consola/README.md).

## 4. Pruebas con el profesor

### 4.0 Red, seguridad y DNS (consola de AWS)

- **VPC → Route tables:** la pública va a un Internet Gateway, la de aplicación al NAT y la de datos no tiene salida.
- **VPC → Security groups** (los `examen-*`): cada uno admite solo a su origen y ninguno abre el puerto 22.
- **EC2 → Load Balancers:** el público es *internet-facing*, el del BFF es *internal*.
- **DNS:** se usa el nombre propio del ALB. No usamos Route 53 ni nip.io: las IP de un ALB cambian, por eso nip.io no
  serviría.

### 4.1 Compra, rechazo y panel (en la app)

| Hacer | Debe verse |
| --- | --- |
| Página *Diagnóstico* | `iss` del directorio, `aud` de `ventas-api`, `scp` = `ventas.crear ventas.leer` |
| Comprar una polera | `PROCESSED` en unos segundos |
| Comprar **3** notebooks | `REJECTED`, motivo `MONTO_SOBRE_LIMITE` |
| *Panel* | La polera aparece; los notebooks **no** |
| *Mis compras* | Las dos, con su estado |

### 4.2 La API rechaza sin token válido (las dos responden `401`)

```powershell
curl.exe -i "$(terraform -chdir=infra output -raw api_url)/bff/catalogo"
```

```powershell
curl.exe -i -H "Authorization: Bearer abc.def.ghi" "$(terraform -chdir=infra output -raw api_url)/bff/catalogo"
```

### 4.3 La venta `PENDING` no aparece en el panel

Sin ayuda dura unos 2 segundos. Para verla, detener el procesador de negocio en `examen-manager`:

```bash
sudo docker service scale examen_ms-negocio=0
```

Comprar en la app: queda `PENDING` en *Mis compras* y **no** sale en el *Panel*. Después:

```bash
sudo docker service scale examen_ms-negocio=2
```

En menos de un minuto pasa a `PROCESSED` y aparece en el panel.

### 4.4 Traza de una venta: de la compra a PostgreSQL

Copiar el **Id de la venta** que muestra la app al comprar. En `examen-kafka-01` (con las funciones de 4.5 pegadas):

```bash
V=pegar-aqui-el-id
for t in ventas-raw ventas-validadas ventas-procesadas; do echo "== $t"; leer $t | grep "$V"; done
```

En `examen-manager` (primero el bloque de 4.8, que define `consulta`):

```bash
V=pegar-aqui-el-id
consulta "select status, reason, created_at, processed_at from venta where event_id='$V'"
consulta "select desde, hacia, fuente, topic, \"partition\", \"offset\" from venta_transicion where event_id='$V' order by id"
```

### 4.5 Errores, DLQ, duplicado y evento tardío (en `examen-kafka-01`)

Pegar primero:

```bash
BS=10.20.10.10:9092,10.20.11.10:9092
evento() { printf '{"eventId":"%s","eventTime":"%s","store":"Tienda Pruebas","storeFormat":"tienda","city":"Santiago","channel":"presencial","category":"ropa","product":"Polera","quantity":%s,"unitPriceClp":1000,"totalClp":%s,"customerId":"cliente-prueba","paymentMethod":"efectivo"}' "$1" "$2" "$3" "$4"; }
enviar() { echo "cliente-prueba|$1" | sudo docker exec -i kafka kafka-console-producer --bootstrap-server $BS --topic ventas-raw --property parse.key=true --property 'key.separator=|'; }
leer() { sudo docker exec kafka kafka-console-consumer --bootstrap-server $BS --topic "$1" --from-beginning --timeout-ms 10000 --isolation-level read_committed 2>/dev/null; }
ahora() { date -u +%Y-%m-%dT%H:%M:%SZ; }
nuevo() { cat /proc/sys/kernel/random/uuid; }
```

Enviar los casos:

```bash
# Venta válida
ID=$(nuevo); enviar "$(evento $ID $(ahora) 2 2000)"
# La misma otra vez (duplicado)
enviar "$(evento $ID $(ahora) 2 2000)"
# Total que no cuadra (2 x 1000 no es 9999)
enviar "$(evento $(nuevo) $(ahora) 2 9999)"
# JSON cortado
enviar '{"eventId":"roto"'
# Venta tardía: hora de hace 10 minutos
TARDE=$(nuevo); enviar "$(evento $TARDE $(date -u -d '10 minutes ago' +%Y-%m-%dT%H:%M:%SZ) 1 1000)"
```

Revisar (cada línea tarda unos 10 segundos):

```bash
leer ventas-procesadas | grep -E "$ID|$TARDE"      # $ID una sola vez; la tardía con "late":true
leer ventas-raw-dlq | tail -3                      # EVENTO_DUPLICADO, TOTAL_INCORRECTO, JSON_MALFORMADO
leer ventas-rechazadas | tail -1                   # TOTAL_INCORRECTO
leer ventas-tardias | tail -1                      # FUERA_DE_GRACIA
```

Agregado por ventana: se publica cuando llega una venta posterior. Esperar 2 minutos y:

```bash
enviar "$(evento $(nuevo) $(ahora) 1 1000)"; sleep 10; leer ventas-agregadas | grep "Tienda Pruebas" | tail -1
```

`sales_count` y `total_clp` no incluyen el duplicado.

### 4.6 Tópicos, réplicas y lag (en `examen-kafka-01`, con `BS` definido)

```bash
sudo docker exec kafka kafka-topics --bootstrap-server $BS --describe --topic ventas-raw
sudo docker exec kafka kafka-consumer-groups --bootstrap-server $BS --describe --all-groups
```

4 particiones, RF 2, `Isr: 1,2`. Un lag de **1** por partición es normal (marca de fin de transacción).

### 4.7 Caída de un broker

1. En `examen-kafka-02`: `sudo docker stop kafka`
2. En `examen-kafka-01`: repetir el `--describe` → `Isr: 1`.
3. En la app, comprar: sigue quedando `PROCESSED`.
4. En `examen-kafka-02`: `sudo docker start kafka`
5. Repetir el `--describe` → vuelve a `Isr: 1,2`.

**No detengan `examen-kafka-01`:** ahí corre también ZooKeeper (punto único de falla).

### 4.8 Estado en PostgreSQL (en `examen-manager`)

```bash
R=us-east-1
EP=$(aws rds describe-db-instances --region $R --db-instance-identifier examen-ventas --query 'DBInstances[0].Endpoint.Address' --output text)
ARN=$(aws rds describe-db-instances --region $R --db-instance-identifier examen-ventas --query 'DBInstances[0].MasterUserSecret.SecretArn' --output text)
export PGPASSWORD=$(aws secretsmanager get-secret-value --region $R --secret-id "$ARN" --query SecretString --output text | python3 -c 'import json,sys; print(json.load(sys.stdin)["password"])')
consulta() { sudo --preserve-env=PGPASSWORD docker run --rm -e PGPASSWORD postgres:16-alpine psql -h "$EP" -U ventas -d ventas -c "$1"; }
consulta "select status, reason, count(*) from venta group by 1,2 order by 1,2"
```

### 4.9 Métricas y logs

En `examen-monitoreo`:

```bash
curl -s localhost:9090/api/v1/query --data-urlencode 'query=sum by (job) (up)'; echo
curl -s localhost:9090/api/v1/query --data-urlencode 'query=sum by (hacia) (ventas_transicion_total)'; echo
curl -s localhost:9090/api/v1/query --data-urlencode 'query=sum by (motivo) (eventos_ignorados_total)'; echo
```

**Latencia** de las ventas procesadas, en segundos (en `examen-manager`, con `consulta` definida). Incluye las que
esperaron durante las pruebas de caída:

```bash
consulta "select count(*) as ventas, round((percentile_cont(0.5) within group (order by extract(epoch from processed_at - created_at)))::numeric,2) as mediana_s, round((percentile_cont(0.95) within group (order by extract(epoch from processed_at - created_at)))::numeric,2) as p95_s from venta where status='PROCESSED'"
```

**Duplicados contados** (en `examen-kafka-01`):

```bash
leer ventas-raw-dlq | grep -c EVENTO_DUPLICADO
```

**Logs de rechazos y duplicados** (en `examen-manager`; muestran motivo, clave y offset, el mensaje original está en la
DLQ):

```bash
sudo docker service logs examen_ms-validador 2>&1 | grep "venta " | tail -5
sudo docker service logs examen_ms-negocio 2>&1 | grep "venta " | tail -5
```

Si ese comando se queda pegado, en Grafana → *Explore* → *Loki*: `{service="examen_ms-validador"} |= "venta "`.

Grafana, desde tu equipo (dejar la terminal abierta; se corta con `Ctrl+C`):

```powershell
.\infra\scripts\abrir-grafana.ps1
```

`http://localhost:3000`, usuario `admin`. La clave, en `examen-monitoreo` (no proyectarla):

```bash
sudo cat /root/grafana-admin
```

No hay un tablero armado: usar **Explore** (Prometheus o Loki).

## 5. Demo: un servidor se satura, entra otro y el primero se cae (15 a 20 minutos)

Debe haber **un solo worker**. Dejar el panel en una terminal:

```powershell
.\infra\scripts\panel-en-vivo.ps1
```

Antes y después de que entre el segundo worker, en `examen-manager`:

```bash
sudo docker node ls
sudo docker service ps $(sudo docker service ls -q) --filter desired-state=running
```

En la consola de AWS, abrir **CloudWatch → Alarms → TargetTracking-examen-workers-AlarmHigh**. En otra terminal:

| Paso | Comando | Qué se ve | Tardó en el ensayo |
| --- | --- | --- | --- |
| 1. Saturar | `.\infra\scripts\demo-caida.ps1 -Paso saturar -Minutos 20` | CPU al 100 %, alarma, deseados 2 | 3,5 min |
| 2. Esperar | — | El nuevo pasa a `InService` y aparece `Ready` | 2 min |
| 3. Repartir | `.\infra\scripts\demo-caida.ps1 -Paso repartir` | Una réplica de cada servicio en cada servidor | 1 min |
| 4. Tumbar | `.\infra\scripts\demo-caida.ps1 -Paso tumbar` | El saturado pasa a `Down`; todo corre en el otro | 15 s |
| 5. Reposición | — | El autoscaling crea un reemplazo | 6 min |

Para volver atrás sin tumbar: `.\infra\scripts\demo-caida.ps1 -Paso calmar`.

Qué explicar:

- Entra otro servidor porque el promedio de CPU supera el 50 % durante 3 minutos.
- Se une solo: lee el token de Parameter Store, hace `docker swarm join` y confirma el *lifecycle hook*.
- Swarm no mueve contenedores que ya corren cuando entra un nodo: por eso se reparte.
- **No digan "sin ningún error":** en el ensayo el BFF no falló, pero el frontend público tuvo 8 respuestas fallidas en
  unos 30 segundos.
- El manager es uno solo: si cae, los contenedores siguen pero no se pueden reprogramar.

## 6. Destruir al terminar

```powershell
.\infra\scripts\destruir.ps1
```

Escribir `yes`. Se pierde la base de datos. No borren `infra/terraform.tfstate`: sin él, Terraform no sabe qué
destruir. Apagar también la app local:

```powershell
docker compose -p dsy1107-split --profile web stop
```
