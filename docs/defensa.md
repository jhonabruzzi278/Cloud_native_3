# Guía de defensa (EP6) — respuestas ancladas a este repositorio

La defensa es **individual**: cada integrante debe poder decir estas respuestas sin leer y señalar el archivo o el
comando que las demuestra. Cada respuesta indica qué se puede mostrar:

- **[Demostrable hoy]** corre en local y hay evidencia versionada.
- **[Demostrado en AWS]** se desplegó en el laboratorio el 13-12-2026 y hay capturas en
  [infra/evidencias/consola](../infra/evidencias/consola/README.md). Si el laboratorio está apagado, se muestra la
  evidencia: no digan que está corriendo.
- **[Demostrado en AWS]** login real con Entra ID y compra contra API Gateway: [aws-login-entra.txt](../infra/evidencias/aws-login-entra.txt).

**Demostración en vivo de la caída de un servidor** (aparte, unos 15 minutos): [COMANDOS.md, sección 5](COMANDOS.md).

## Guion de 10 minutos (estado actual)

Antes de empezar, desde `services/`: `docker compose -p dsy1107-split up -d` y el perfil `web` según
[frontend/README.md](../services/frontend/README.md). Tengan abiertas las evidencias como plan B.

| Tiempo | Bloque | Qué mostrar | Estado |
| --- | --- | --- | --- |
| 0:00–1:00 | Arquitectura y red | [Diagramas](diagramas/README.md) y [la matriz de seguridad](../infra/security.tf#L16) | Demostrado en AWS |
| 1:00–2:00 | Identidad y API | Página *Diagnóstico* de la SPA; matriz de tokens contra el BFF en [04-bff-e2e.txt](../services/evidencias/04-bff-e2e.txt) | Login real y compra por API Gateway demostrados |
| 2:00–3:00 | Carrito | Comprar en `/carrito`; se ve `PENDING` y cambia solo | Demostrable hoy |
| 3:00–5:00 | Procesamiento separado | Los dos servicios; un producto caro (rechazo) y la DLQ; contrato en [contrato-eventos.md](contrato-eventos.md) | Demostrable hoy |
| 5:00–6:00 | PostgreSQL y panel | Historial en `/mis-compras`; `/panel` solo muestra `PROCESSED` | Demostrable hoy |
| 6:00–7:30 | Swarm | [stack-local.txt](../infra/evidencias/stack-local.txt) (un nodo). El worker agregado por ASG **no** se puede mostrar sin AWS | Parcial |
| 7:30–8:30 | Kafka y monitoreo | [08-caida-broker.txt](../services/evidencias/08-caida-broker.txt): ISR, lag y recuperación | Demostrable hoy |
| 8:30–10:00 | Preguntas y mejora | Mejora prioritaria: 3 brokers con RF=3 y `min.insync.replicas=2`, sin ZooKeeper (KRaft) | — |

**Desde el despliegue en AWS:** en los bloques de red, Swarm y Kafka usen las capturas 02–09 y 15–17 y
[aws-caida-broker.txt](../infra/evidencias/aws-caida-broker.txt).

## Preguntas

### 1. ¿Por qué separaron validación y procesamiento de negocio? [Demostrable hoy]

Cambian por motivos distintos (el formato del origen frente a las reglas del negocio). El validador no tiene estado, así
que se reinicia y escala sin restaurar nada; el de negocio guarda dedupe, ventanas y tiempo observado. Un mensaje
ilegible nunca llega al servicio con estado. **Costo que hay que decir:** dos tópicos, dos imágenes y dos grupos más,
y un salto más por venta. Ver [ADR 0001](adr/0001-separar-validador-y-procesador-de-negocio.md).

### 2. ¿Qué valida el primer servicio y qué regla aplica el segundo? [Demostrable hoy]

- `ms-validador`: que sea un único JSON, campos y tipos, `eventTime`, cantidad y precio positivos, total coherente y
  clave igual a `customerId`; normaliza. [SaleValidationProcessor](../services/ms-validador/src/main/java/cl/duoc/ventas/validador/SaleValidationProcessor.java#L76)
- `ms-negocio`: idempotencia por `eventId`, [se mira si ya se contó](../services/ms-negocio/src/main/java/cl/duoc/ventas/negocio/SaleBusinessProcessor.java#L64),
  recalcula el total en 64 bits y rechaza sobre 10.000.000 ([la regla](../services/ms-negocio/src/main/java/cl/duoc/ventas/negocio/SaleBusinessProcessor.java#L79)).
  Se prueban con `TopologyTestDriver`: 8 pruebas del validador y 7 del de negocio.
- La regla del monto es una decisión del equipo (el encargo no la fija): prepárense para justificarla.

### 3. ¿Cómo evitan perder la venta entre guardar PENDING y publicar en Kafka? [Demostrable hoy]

Outbox: la venta y el evento se guardan en **una transacción**
([checkout](../services/crud/src/main/java/cl/duoc/ventas/crud/orden/CheckoutService.java#L57)).
Un publicador toma las filas con [FOR UPDATE SKIP LOCKED](../services/crud/src/main/java/cl/duoc/ventas/crud/outbox/OutboxRepository.java#L42)
(varias réplicas no toman la misma), envía con `acks=all` y marca `published_at` solo tras el ack. Es **al menos una
vez**: si el proceso muere entre el ack y el commit, reenvía; `ms-negocio` descarta la copia por `eventId`. El
reintento del cliente lo cubre la `Idempotency-Key`
([restricción única](../services/crud/src/main/resources/db/migration/V1__esquema.sql#L32)).

### 4. ¿Por qué el panel solo muestra ventas PROCESSED? [Demostrable hoy]

El CRUD consulta por el estado persistido; el frontend no lee tópicos y no existe parámetro de estado (mandarlo da
400). `PROCESSED` y `REJECTED` son terminales en dos capas: el
[UPDATE condicionado](../services/crud/src/main/java/cl/duoc/ventas/crud/venta/VentaRepository.java#L100)
y un [trigger](../services/crud/src/main/resources/db/migration/V1__esquema.sql#L80).

### 5. ¿Qué token valida API Gateway y qué claims usa? [BFF demostrable; API Gateway: 401 en AWS, login pendiente]

El **access token** (no el ID token): firma contra el JWKS del tenant, `iss` v2, `aud` = client id de la API, `exp` y
`scp` (`ventas.crear` para comprar, `ventas.leer` para consultar). El ID token tiene como `aud` la SPA y se rechaza.
API Gateway: [authorizer](../infra/apigateway.tf#L34). El BFF vuelve a verificarlo
([JwtConfig](../services/bff/src/main/java/cl/duoc/ventas/bff/seguridad/JwtConfig.java#L60)) y
saca el cliente del claim `oid`. En la SPA: [acquireTokenSilent](../services/frontend/src/auth/entra.js#L29).

### 6. ¿Qué cambia al detener un broker si RF=2? [Demostrable hoy y demostrado en AWS]

En AWS, con `kafka-02` detenido: ISR `1`, el broker 1 lidera todo, 142 particiones subreplicadas y 20 de 20 compras
procesadas; ISR completo 19 s después de arrancarlo y 35 de 35 ventas procesadas
([aws-caida-broker.txt](../infra/evidencias/aws-caida-broker.txt)).

Con `kafka-2` caído: el ISR pasa de `1,2` a `1`, el otro broker lidera todas las particiones y aparecen 142
particiones subreplicadas. Como `min.insync.replicas=1` y `acks=all`, se sigue escribiendo, **sin copia de respaldo**
mientras dure. Al volver, el ISR se completa en unos 14 s. Con `min.insync.replicas=2` las escrituras se rechazarían
apenas cayera un broker. Evidencia: [08-caida-broker.txt](../services/evidencias/08-caida-broker.txt).

**Dos límites que hay que decir sin que se los pregunten:**

- **No siempre sigue procesando.** En 9 caídas en este equipo, el pipeline se recuperó solo en 7 (entre 10 y 93 s) y en
  2 `ms-negocio` quedó detenido hasta que el broker volvió. Las ventas quedaron `PENDING` y luego se procesaron: no se
  perdió ni se duplicó ninguna. No determinamos la causa. Ver
  [09-caida-broker-estancamiento.txt](../services/evidencias/09-caida-broker-estancamiento.txt).
- **Si cae la máquina `kafka-01`** se va también el único ZooKeeper: nadie elige líderes y, si la partición o los
  coordinadores estaban ahí, las ventas esperan hasta que vuelva.

### 7. ¿Exactly-once elimina cualquier venta duplicada? [Demostrable hoy]

No. `exactly_once_v2` evita que **el mismo offset** produzca dos resultados tras una caída. Si el origen envía dos veces
la misma venta son dos offsets distintos y ambos son "nuevos": eso lo resuelve el almacén de `eventId` (24 h, por
partición de `customerId`). No cubre: el mismo `eventId` con otro cliente, repeticiones después de 24 h, ni dos ventas
con ids distintos que un humano consideraría la misma.

### 8. ¿Cómo agregan una EC2 worker al Swarm de forma segura? [Demostrado en AWS]

El ASG la crea; [el hook de lanzamiento](../infra/swarm.tf#L99) la mantiene fuera de servicio. El
[arranque](../infra/user_data/worker.sh.tftpl#L29) lee la IP y el token de Parameter Store
(`SecureString`) con su rol, hace `join` y solo entonces responde `CONTINUE` (si falla, `ABANDON`). El token no está en
Git, ni en el user-data ni en los logs; los puertos de Swarm solo se abren entre nodos. Al bajar, se
[drena desde el manager](../infra/termination.tf#L25) antes de terminar.

### 9. ¿Swarm reubica automáticamente las tareas cuando aparece el worker? [Demostrado en AWS]

No. Las tareas en ejecución se quedan donde están. Se redistribuyen con `docker service update --force` o al escalar, y
se comprueba con `docker service ps`. El ASG agrega máquinas, no réplicas. Ver [swarm-limites.md](swarm-limites.md).

### 10. ¿Qué indica el lag y qué harían si crece? [Demostrable hoy]

Mensajes escritos que el grupo aún no confirma. Se mira con `kafka-consumer-groups --describe --group ms-negocio`.
Si crece: revisar errores, rebalanceos y recursos; escalar el consumidor **hasta 4 instancias** (particiones); más allá
hay que agregar particiones. **Detalle que sorprende:** en tópicos escritos en transacciones queda 1 de lag por
partición aunque no haya nada pendiente: es el marcador `COMMIT`, que ocupa un offset. Por eso `ms-crud` muestra 6.

### 11. ¿Qué pasa con un evento tardío pero válido? [Demostrable hoy]

Se usa `eventTime`, no la hora de llegada. Ventana de 60 s y gracia de 30 s. Dentro de la gracia se suma; fuera,
[se desvía](../services/ms-negocio/src/main/java/cl/duoc/ventas/negocio/LateEventClassifier.java#L64)
a `ventas-tardias`, **pero sigue siendo una venta procesada** (`late=true`): no es un mensaje inválido ni va a la DLQ.

### 12. ¿Por qué PostgreSQL queda fuera de los discos de Swarm? [Demostrado en AWS]

Los volúmenes locales no se replican: si la tarea cambia de nodo, los datos no la siguen, y un scale-in borra el disco.
RDS da persistencia independiente, backups de 7 días, red privada y la clave en Secrets Manager
([data.tf](../infra/data.tf#L21)). Límite: una sola AZ. Restauración en
[postgres.md](postgres.md).

### 13. ¿Qué hace que una subred sea pública o privada? [Demostrado en AWS]

Su **tabla de rutas**, no el nombre ni `MapPublicIpOnLaunch`. Pública: `0.0.0.0/0` al Internet Gateway. De aplicación:
`0.0.0.0/0` al NAT. De datos: sin ruta por defecto. Ver [network.tf](../infra/network.tf#L93)
y la prueba que lo exige en [infra.tftest.hcl](../infra/tests/infra.tftest.hcl).

### 14. ¿Cómo administran una EC2 privada sin SSH entrante? [Demostrado en AWS]

SSM Agent + rol de instancia: el agente abre una conexión **saliente** HTTPS (por el NAT) a Systems Manager; no hay
puerto 22 en ningún grupo de seguridad. Desde el computador: AWS CLI + Session Manager plugin,
`aws ssm start-session --target <id>`.

### 15. ¿Qué papel cumple nip.io y cuándo no sirve?

Es DNS que devuelve la IP escrita en el nombre; no enruta ni reemplaza Route 53. No sirve para un ALB porque sus IP
cambian: se usa el DNS nativo del ALB o un Alias de Route 53. Este proyecto no usa nip.io (usa el DNS del ALB y, para
HTTPS, el dominio de CloudFront).

### 16. Propongan una mejora prioritaria, con fundamento

Tres brokers en tres AZ, RF=3, `min.insync.replicas=2` y KRaft. Motivo medido: con `kafka-01` caído se va también el
único ZooKeeper y no se pueden elegir líderes. Segunda: 3 managers de Swarm.

## Para estudiar

- Cada uno explica **todo** el recorrido de una venta, no solo su parte.
- Practiquen abriendo los enlaces de esta guía y leyendo ese código en voz alta.
- Quien no escribió una parte, que la explique a los demás: así aparecen los huecos.
