# Análisis y plan de preparación — Examen Transversal DSY1107 (Edición 2026)

> Integrantes: Victor Silva, Darlette Morales y Jonathan Guerra.
> Este documento compara lo que existe hoy en este repositorio con lo que exige el **nuevo** encargo
> "Comercio reactivo con Kafka" (EP5) y su defensa (EP6), y propone un plan concreto para llegar a la entrega.
> Fuentes: `EFT_DSY1107_Estudiante_encargo.pdf`, `EFT_DSY1107_Estudiante_presentación.pdf`,
> `GUIA-DOCKER-SWARM-2-EC2.pdf` y el repo de referencia
> [`franciscobrioneslavados/aws-docker-swarm-lab`](https://github.com/franciscobrioneslavados/aws-docker-swarm-lab).

> **Avance (paso 1 del plan, hecho):** el Kafka Streams único ya está dividido en [`services/ms-validador`](services/ms-validador)
> y [`services/ms-negocio`](services/ms-negocio) (15 pruebas, verificado de punta a punta sobre Kafka real), con
> [contrato de eventos](docs/contrato-eventos.md) y [ADR 0001](docs/adr/0001-separar-validador-y-procesador-de-negocio.md).
> Ver [services/README.md](services/README.md). **Lo que falta, por fases y con criterios de aceptación:
> [docs/PLAN_IMPLEMENTACION.md](docs/PLAN_IMPLEMENTACION.md).** Lo descrito abajo como estado "actual" corresponde al punto de partida.

## 0. Conclusión en una frase

**El repositorio actual resuelve el encargo anterior (un solo Kafka Streams que valida, dedupe y agrega
en un proceso), no el encargo 2026.** El nuevo encargo pide una arquitectura distribuida completa en AWS:
dos frontends con Entra ID, API Gateway con JWT, un BFF, un MS CRUD con Outbox sobre PostgreSQL/RDS,
**dos microservicios desplegables por separado** (validación y negocio) y todo corriendo en Docker Swarm
sobre EC2 con Auto Scaling. Nada de la capa web/auth/API Gateway/BFF/CRUD/Postgres/Swarm/Terraform existe
todavía. Lo que sí existe — la lógica de validación, deduplicación, ventanas de tiempo y observabilidad —
es reutilizable y es la parte más difícil de la Pauta (criterio 5 y 6, 32% del EP5), así que el equipo
parte con ventaja ahí, pero falta construir el resto de la arquitectura casi desde cero.

## 1. Qué exige el encargo 2026 (resumen)

Flujo de negocio: carrito → venta `PENDING` → `ms-procesador-1 (validación)` → `ms-procesador-2 (negocio)` →
`PROCESSED` persistido en PostgreSQL → panel de ventas consulta solo `status=PROCESSED`.

Piezas obligatorias (sección 3 del encargo):

| Pieza | Requisito clave |
| --- | --- |
| Frontend(s) | Carrito + checkout, y panel de ventas procesadas (2 apps o 1 con 2 vistas). |
| Identidad | Microsoft Entra ID, OIDC + OAuth2 Authorization Code con PKCE. Usar **access token** para la API, nunca el ID token. |
| Entrada API | AWS API Gateway HTTP API, JWT authorizer (issuer/audience/scopes). Rechazar sin token válido. |
| Conexión privada | API Gateway → VPC Link → ALB interno → BFF. El navegador nunca llega directo a microservicios, Kafka ni PostgreSQL. |
| BFF | Orquesta y da contrato a las vistas; **no** concentra lógica de procesamiento de ventas. |
| MS CRUD | Catálogo + consulta de ventas. Al aceptar venta: registro `PENDING` + evento Outbox en **una transacción** PostgreSQL; un publicador lleva el evento a `ventas-raw` (evita doble escritura DB/Kafka). Consume `ventas-procesadas`/`ventas-rechazadas` y actualiza estado. Panel filtra `status=PROCESSED`. |
| PostgreSQL | Privado y persistente, fuera de Swarm. Recomendado: Amazon RDS. |
| MS procesador 1 (validación) | Valida JSON/schema, campos, timestamp, cantidad/precio. No calcula negocio. `ventas-raw` → válidos a `ventas-validadas`; inválidos a `ventas-raw-dlq` + evento `ventas-rechazadas`. |
| MS procesador 2 (negocio) | Dedupe por `eventId`, reglas de negocio, total final, `eventTime` + ventana por tienda, idempotencia recuperable. `ventas-validadas` → `ventas-procesadas` (venta final) + `ventas-agregadas` (ventana). |
| Kafka | 2 EC2 dedicadas (brokers separados), ZooKeeper, **RF=2** (nunca RF=3). Topics de entrada/intermedio/procesado/rechazado/DLQ/agregación con partición/RF/retención justificadas. |
| Swarm | Manager fijo fuera del ASG + 1 worker inicial; ASG puede sumar un 3er worker (bootstrap + join seguro). Sin alta disponibilidad de manager (1 nodo): hay que explicar el límite. |
| Observabilidad | Prometheus/Grafana/Loki/Alloy (o equivalente); lag de consumidor, contadores/latencias de procesados/rechazados/duplicados. |
| Red | ≥2 AZ, route tables como prueba de público/privado (no el nombre ni `MapPublicIpOnLaunch`). ALB público en subnet pública; Swarm/Kafka/ALB interno en privadas; PostgreSQL en subnet de datos aislada. SG mínimos: ALB→frontend, VPC Link→ALB interno→BFF, Swarm→Kafka:9092, Swarm→PostgreSQL:5432, ZooKeeper:2181 solo entre componentes Kafka. |
| Administración | SSM Session Manager, sin SSH público. NAT Gateway o VPC endpoints (SSM/ssmmessages/ec2messages, ECR, S3) si no hay NAT. |
| DNS | DNS nativo del ALB o Alias Route 53. `nip.io` opcional solo con IP estable; nunca apuntando a IPs dinámicas del ALB. |

Casos que hay que demostrar en vivo (sección 4): carrito normal, venta inválida → DLQ, duplicado por
`eventId`, evento fuera de orden (ventana/gracia), token inválido rechazado, broker caído → ISR/recuperación,
scale-out de Swarm, diseño de subredes con route tables, administración SSM/DNS, y reintento sin pérdida ni
doble conteo (Outbox).

## 2. Qué existe hoy en el repositorio

| Carpeta | Contenido real | Para qué servía (encargo anterior) |
| --- | --- | --- |
| `app/app/` | Un solo Kafka Streams (Java 21) con 4 pasos en el mismo proceso: validación → dedupe por `eventId` → clasificación de tardíos → ventana tumbling 60 s/gracia 30 s. 2 brokers + 1 ZooKeeper en `docker-compose` plano (no Swarm). Productor CLI de pruebas. 6 tests con `TopologyTestDriver`. Scripts PowerShell de escenarios con evidencias. | Resolvía un encargo centrado solo en el pipeline Kafka de un vendedor, sin web, sin auth, sin AWS. |
| `monitoring/monitoring/` | Prometheus + Grafana + Loki + Alloy, pensado para desplegarse en EC2 "del curso" (guías de scrapeo). | Observabilidad reusable, pero apuntando a una topología distinta. |
| `entrega/` | Zips y carpetas de la entrega **anterior** (Silva, Morales, Guerra) para EP5/EP6 viejos. | Histórico; no aplica al encargo 2026. |
| Repo de referencia (`aws-docker-swarm-lab`, no está en este repo) | Terraform: VPC con 2 AZ (público/privado calculado por `cidrsubnet`), ALB público, manager EC2 fijo + ASG de 1 worker (máx. 2), SSM, IMDSv2, cifrado de volúmenes, lifecycle hook de terminación. Despliega solo **NGINX** de ejemplo. | Es exactamente la "guía breve" del PDF `GUIA-DOCKER-SWARM-2-EC2.pdf`: sirve de **base de networking y Swarm**, pero el propio README de ese repo aclara que **no** despliega Kafka, RDS, API Gateway, Entra ID, BFF, CRUD ni procesadores — eso es tarea del equipo. |

Nada en el repo local ni en el de referencia cubre: frontend, Entra ID, API Gateway, BFF, MS CRUD,
PostgreSQL/RDS, Outbox, Docker Swarm con la app real, ni Kafka en EC2 dedicadas. Una búsqueda de esas
palabras clave en el repo (`entra`, `api gateway`, `bff`, `rds`, `vpc link`, `terraform`) no encuentra nada
salvo coincidencias accidentales en el monitoreo.

## 3. Mapeo contra la pauta de evaluación

### EP5 · Encargo (pesos del documento 1)

| # | Indicador | Peso | Estado actual | Brecha principal |
| - | --- | --: | --- | --- |
| 1 | Límites entre servicios | 12% | **0%** — hoy es 1 solo proceso, no 2 servicios desplegables. | Partir `StreamsApp` en `ms-validador` y `ms-negocio`, cada uno con su Dockerfile/imagen. |
| 2 | Subredes, seguridad de red, administración | 12% | **0%** en este repo (existe en el repo de referencia, pero no integrado ni con RDS/Kafka/BFF ubicados). | Extender el Terraform de referencia: subnet de datos, SG de RDS/Kafka/BFF, VPC endpoints o NAT, DNS. |
| 3 | Frontends, Entra ID, API Gateway | 14% | **0%** — no hay frontend ni registro de app en Entra ID ni API Gateway. | Construir carrito+panel, registrar app Entra ID (Auth Code + PKCE), API Gateway HTTP API + JWT authorizer + VPC Link. |
| 4 | BFF, MS CRUD, PostgreSQL | 15% | **0%** — no hay BFF, no hay CRUD, no hay Postgres/RDS, no hay Outbox. | Nuevo servicio BFF + nuevo servicio CRUD con tabla `ventas` + tabla/patrón Outbox + RDS. |
| 5 | Pipeline Kafka y separación de procesadores | 18% | **~40%** — la lógica de validación y de negocio existe, pero en un solo proceso y con topics distintos a los pedidos. | Separar en 2 servicios; renombrar/crear topics `ventas-validadas`, `ventas-procesadas`, `ventas-rechazadas` (agregar junto a los ya existentes `ventas-raw`, `ventas-raw-dlq`, `ventas-agregadas`). |
| 6 | Errores, DLQ, idempotencia, `eventTime` | 14% | **~70%** — ya hay DLQ con payload+motivo, dedupe por `eventId` con store persistente, ventana+gracia con tardíos no confundidos con inválidos, y tests que lo prueban. | Adaptar a la nueva topología de 2 servicios; agregar el evento correlacionable `ventas-rechazadas` (hoy el rechazo solo va a la DLQ interna); sumar el caso "reintento sin pérdida/doble conteo" vía Outbox (hoy no existe outbox porque no hay DB todavía). |
| 7 | Swarm, autoscaling y resiliencia | 10% | **0%** en este repo — hoy es `docker-compose` plano, no `docker stack deploy`. El repo de referencia sí resuelve manager/worker/ASG, pero con NGINX. | Convertir `compose.yaml` en `stack.yml` de Swarm; mover Kafka a 2 EC2 dedicadas; desplegar BFF/CRUD/MS1/MS2/frontends como servicios Swarm; conectar con el Terraform de referencia. |
| 8 | Pruebas, observabilidad, entrega reproducible | 5% | **~60%** — hay tests unitarios y un dashboard Grafana/Loki/Prometheus funcionando localmente; falta que corran contra la arquitectura nueva y sin secretos en AWS. | Replicar a la topología nueva; agregar pruebas del Outbox, del BFF/CRUD y de auth. |

Estimado de puntaje ponderado si se entregara **hoy**: aproximadamente
`18%×40% + 14%×70% + 5%×60% ≈ 7.2 + 9.8 + 3 = 20%` sobre 100%, porque los otros 5 indicadores (71% del peso)
están en 0%. Esto no es un diagnóstico pesimista gratuito: es la lectura literal de la pauta frente al
contenido real del repo, y sirve para priorizar.

### EP6 · Presentación (documento 3)

Mismo patrón: los indicadores 5 (Kafka errores/DLQ/duplicados, 18%) y 7 (Kafka resiliencia, 8%) son los
mejor cubiertos hoy; los indicadores 2, 3, 4 y 6 (subredes, Entra ID/API Gateway, persistencia/CRUD, Swarm
scale-out — 50% del peso) dependen de la infraestructura que aún no existe.

## 4. Qué se puede reutilizar (y cómo migrarlo)

El código Java de `app/app/src/main/java/cl/duoc/ventas/` no se descarta: se **reparte** entre los dos
microservicios nuevos.

| Clase actual | Responsabilidad hoy | Destino en la arquitectura 2026 |
| --- | --- | --- |
| `SaleValidationProcessor` | Valida JSON/campos/total/`eventTime` | Núcleo de **`ms-validador`** (procesador 1). Cambia su salida: válidos → `ventas-validadas` (hoy iban directo a la ventana); inválidos → `ventas-raw-dlq` **+** nuevo evento en `ventas-rechazadas`. |
| `DeduplicationProcessor` | Dedupe por `eventId` con store persistente | Pasa a **`ms-negocio`** (procesador 2), que ahora consume de `ventas-validadas` en vez de leer directo de `ventas-raw`. |
| `LateEventClassifier` + ventana tumbling/gracia | Política de tardíos y agregación por tienda | También a **`ms-negocio`**: calcula el total final, emite `ventas-procesadas` (venta final) y `ventas-agregadas` (ventana), conservando la lógica de gracia ya probada. |
| `Sale`, `WindowResult`, `JsonSerde`, DTOs | Contratos de evento | Base del "Contrato/versionado de eventos" que pide el entregable 5.3; solo falta agregar `Rejection` como evento de `ventas-rechazadas` (ya existe como forma interna de la DLQ, falta publicarlo como tópico propio) y un DTO de resultado final de venta para `ventas-procesadas`. |
| `StreamsAppTest` (6 pruebas, `TopologyTestDriver`) | Prueba la topología sin brokers | Se divide en pruebas de `ms-validador` (schema/campos) y de `ms-negocio` (dedupe/ventana/gracia), reusando casi literal el cuerpo de cada prueba. |
| Config de tópicos (`ventas-raw` 4 particiones RF2, `ventas-agregadas` 2/RF2, `ventas-raw-dlq` 4/RF2) | Ya sigue el patrón RF=2 pedido | Se mantiene; se agregan `ventas-validadas` y `ventas-rechazadas` con el mismo criterio de partición/retención documentado. |
| `monitoring/` + `monitoreo/` (Prometheus/Grafana/Loki/Alloy, dashboard EP5) | Observabilidad local y guía EC2 | Se adapta a los nuevos targets (2 servicios en vez de 1, BFF/CRUD) y a Swarm; el dashboard y los paneles de lag/DLQ/duplicados se extienden en vez de rehacerse. |
| Glosario de conceptos del README | Explica RF/ISR/acks/min.insync.replicas | Reutilizable tal cual para la defensa EP6 (varias preguntas de la pauta de defensa son exactamente estos conceptos). |

Lo que **no** se reutiliza: el `docker-compose.yaml` actual no es un `stack.yml` de Swarm (no tiene
`deploy:`, réplicas, `update_config`, redes `overlay` ni `external: true`), así que se reescribe siguiendo
el ejemplo de la guía (`GUIA-DOCKER-SWARM-2-EC2.pdf`, sección 4).

## 5. Lo que aporta el repo de referencia y lo que le falta

`aws-docker-swarm-lab` resuelve correctamente la mitad "infraestructura de cómputo" del criterio 2 y 7:

- VPC con 2 AZ, subnets públicas/privadas calculadas por ruta (no por nombre), NAT Gateway.
- ALB público → Swarm ingress → manager EC2 fijo + ASG de workers (SSM, IMDSv2, cifrado, lifecycle hook).
- Mecanismo Parameter Store (`SecureString`) para pasar IP del manager y el token worker al bootstrap de forma
  segura (nunca en Git/AMI/user-data en texto plano).

Le falta, explícitamente declarado en su propio README, todo lo "funcional": Kafka, PostgreSQL/RDS, API
Gateway, Entra ID, BFF, CRUD y los procesadores. Además, para cumplir el encargo completo hay que **sumarle**:

- Subnet de datos aislada para RDS (el lab de referencia no la tiene; solo público/privado).
- 2 EC2 adicionales y dedicadas para Kafka (el lab no las crea).
- API Gateway HTTP API + JWT authorizer + VPC Link hacia un ALB **interno** (el lab solo tiene el ALB público).
- Integración Entra ID (fuera de alcance de Terraform de cómputo; es configuración en Azure + código del
  frontend).
- Lifecycle hook de **lanzamiento** (el lab usa grace period ELB de 30 min como atajo y lo dice
  explícitamente: "esta simplificación de la demo no sustituye el requisito de la entrega" — la guía del
  examen exige el lifecycle hook de lanzamiento real).

## 6. Plan de acción recomendado (por impacto en la nota)

Orden sugerido para maximizar puntaje con el esfuerzo disponible, agrupando por peso combinado EP5+EP6:

1. **Pipeline Kafka de 2 servicios** (18%+18%=36% combinado). Ya hay 70% del trabajo de lógica hecho:
   dividir el código, crear los tópicos nuevos, dos Dockerfiles/imagenes, y actualizar los 6 tests.
   *Menor esfuerzo relativo, mayor puntaje ya ganado.*
2. **BFF + MS CRUD + PostgreSQL/RDS + Outbox** (15%+15%=30% combinado). Es el bloque más grande que falta
   por completo. Empezar por el modelo de datos (`ventas`, tabla/outbox), el publicador que lee el outbox y
   escribe a `ventas-raw`, y el consumidor de `ventas-procesadas`/`ventas-rechazadas`.
3. **Frontends + Entra ID + API Gateway** (14%+10%=24% combinado). Depende de 2: necesita el BFF arriba.
   Partir por el registro de la app en Entra ID y un frontend mínimo (carrito) que obtenga el access token;
   luego el panel de ventas procesadas; luego API Gateway + JWT authorizer + VPC Link.
4. **Swarm real + Terraform ampliado** (10%+12%=22% combinado). Tomar el Terraform de referencia como base
   y sumar: Kafka EC2 dedicadas, subnet de datos + RDS, ALB interno, VPC Link, lifecycle hook de lanzamiento,
   `stack.yml` con todos los servicios.
5. **Subredes/seguridad/SSM/DNS como evidencia** (12%+13%=25% combinado) — en gran parte sale "gratis" del
   paso 4 si el Terraform queda bien hecho; lo que falta es **capturar la evidencia** (route tables, SG,
   sesión SSM) pedida en la sección 4 y 5 del encargo.
6. **Observabilidad y reproducibilidad** (5%+5%=10% combinado) — extender lo que ya funciona en
   `monitoring/`/`monitoreo/` a la topología final.
7. **Comunicación y defensa individual** (7% en EP6) — no es técnico: cada integrante debe poder explicar
   el diseño completo, no solo "su" parte. Usar la sección 5 del PDF de presentación (preguntas de defensa)
   como guía de estudio individual.

## 7. Estructura de repositorio propuesta

Para que el repo final se entienda de un vistazo (y cumpla "repositorio sin secretos" del criterio 8),
se sugiere evolucionar la carpeta `app/` actual hacia:

```
infra/                      # Terraform (parte de aws-docker-swarm-lab + extensiones)
├── network/                # VPC, subnets (pública/privada/datos), route tables, NAT/endpoints
├── swarm/                  # manager, ASG workers, lifecycle hooks, SSM
├── kafka/                  # 2 EC2 dedicadas para brokers + ZooKeeper
├── data/                   # RDS PostgreSQL, subnet group, SG
└── api/                    # API Gateway HTTP API, JWT authorizer, VPC Link, ALB interno

services/
├── frontend-carrito/       # SPA: catálogo + checkout, OIDC Auth Code + PKCE contra Entra ID
├── frontend-panel/         # SPA o vista: panel de ventas PROCESSED
├── bff/                    # Orquesta llamadas, autorización contextual, sin lógica de ventas
├── crud/                   # Catálogo, estado de ventas, Outbox transaccional, PostgreSQL
├── ms-validador/           # (ex SaleValidationProcessor) ventas-raw -> ventas-validadas | rechazadas+DLQ
└── ms-negocio/             # (ex Dedup+Late+Window) ventas-validadas -> ventas-procesadas + ventas-agregadas

stack.yml                   # Docker Swarm: todos los servicios anteriores
docs/
├── adr/                    # ADR breve: por qué 2 procesadores y no uno (o alternativa)
├── contrato-eventos.md     # Versionado de eventos + tabla de transición PENDING->PROCESSED/REJECTED
└── evidencias/             # Igual que hoy: capturas, salidas de comandos, route tables, SG, SSM
```

`monitoring/` y los scripts de `app/app/scripts` y `app/app/evidencias` se mantienen como base y se
extienden en lugar de reescribirse.

## 8. Decisiones que el equipo debe tomar antes de construir (no son técnicas de código)

- **Cuenta/región AWS** a usar y quién tiene el `instance_profile_name` con permisos SSM/Parameter Store
  que exige `aws-docker-swarm-lab` (variable obligatoria sin default).
- **Tenant de Microsoft Entra ID** donde registrar la aplicación (Authorization Code + PKCE), y quién la
  administra.
- **Nombre de dominio o estrategia DNS**: DNS nativo del ALB (más simple, recomendado) vs. Alias de Route 53
  (si ya hay una zona hospedada) vs. `nip.io` (solo si se fija una IP estable, p. ej. EIP en un NLB —
  el encargo advierte que no debe apuntar a IPs dinámicas del ALB).
- **Cómo evitar secretos en Git**: credenciales de RDS y el token worker de Swarm van en Secrets
  Manager/Parameter Store o Docker secrets, nunca en `stack.yml` ni en `user-data` en texto plano (el lab de
  referencia ya usa `SecureString` para el token; seguir el mismo patrón para las credenciales de Postgres).

## 9. Checklist de entregables (sección 5 del encargo)

- [ ] Repos con código fuente, pruebas, Dockerfiles, `stack.yml`, scripts de tópicos e IaC — sin secretos.
- [ ] README reproducible + diagrama de arquitectura actualizado (ya existe `arquitectura_encargo.mmd`;
      hay que rehacerlo para la topología de 2026).
- [x] ADR breve: por qué separar MS validador y MS de negocio (o alternativa justificada) → [ADR 0001](docs/adr/0001-separar-validador-y-procesador-de-negocio.md).
- [x] Contrato/versionado de eventos + tabla de transición `PENDING → PROCESSED/REJECTED` → [contrato-eventos.md](docs/contrato-eventos.md).
- [ ] Pruebas automatizadas de reglas, DLQ, idempotencia, persistencia y al menos un caso temporal, con
      evidencia de ejecución (base ya existe en `StreamsAppTest`, falta extender a BFF/CRUD).
- [ ] Evidencia de auth válida/inválida, flujo de compra, lista filtrada, lag/ISR, escala Swarm y
      recuperación.
- [ ] Capturas/salidas de route tables, SG, subnets/AZ, SSM y DNS.

---
*Documento generado como parte de la preparación para el Examen Transversal 2026 (DSY1107). Actualízalo a
medida que cada pieza del plan de la sección 6 se complete, marcando el checklist de la sección 9.*
