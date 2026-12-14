# DSY1107 · Ventas con Kafka en AWS (examen transversal 2026)

**Integrantes:** Victor Silva, Darlette Morales y Jonathan Guerra.

Una tienda en línea: el cliente arma un carrito, la venta queda `PENDING`, dos procesadores Kafka la revisan y solo
cuando está guardada como `PROCESSED` aparece en el panel. Login con Microsoft Entra ID, todo en AWS con Terraform.

![Infraestructura en AWS](docs/diagramas/01-infraestructura.svg)

## Cómo funciona

1. La web (React) inicia sesión en Entra ID y llama a **API Gateway** con el token.
2. El **BFF** pide al **MS CRUD** guardar la venta y su evento en PostgreSQL, en una sola transacción (*Outbox*).
3. **ms-validador** descarta lo mal formado; **ms-negocio** elimina duplicados, aplica reglas y agrega por tienda.
4. El CRUD marca la venta `PROCESSED` o `REJECTED`.

![Una compra, de principio a fin](docs/diagramas/03-compra.svg)

Los demás diagramas (aplicación, login, Kafka, estados, base de datos y escalado) están en
[docs/diagramas](docs/diagramas/README.md).

## Levantarlo y probarlo

Todos los comandos, en orden: **[docs/COMANDOS.md](docs/COMANDOS.md)**.

## Qué hay en cada carpeta

| Carpeta | Contenido |
| --- | --- |
| [services](services) | Web, BFF, CRUD y los dos procesadores, con sus pruebas |
| [infra](infra/README.md) | Terraform (red, Swarm con autoscaling, Kafka, RDS, API Gateway, monitoreo) y scripts |
| [stack.yml](stack.yml) | Servicios de Docker Swarm |
| [docs](docs) | Comandos, [guía de defensa](docs/defensa.md), [contrato de eventos](docs/contrato-eventos.md), [decisión de los dos procesadores](docs/adr) y diagramas |
| [app/app](app/app) | Entrega parcial anterior (EP5/EP6, solo Kafka) |

## Pruebas

83 pruebas en los servicios, 18 en la web y 5 en Terraform. Las pruebas hechas en AWS están en
[infra/evidencias](infra/evidencias) y las [capturas de la consola](infra/evidencias/consola/README.md).

## Límites conocidos

- Un solo manager de Swarm y un solo ZooKeeper: son puntos únicos de falla.
- Kafka con 2 brokers y `min.insync.replicas=1`: sigue escribiendo con uno caído, con menos garantía.
- En el laboratorio no hay CloudFront, así que el login se usa desde `http://localhost:5173`.
- No se cuentan los duplicados ni se mide la latencia como métricas, y no hay tablero en Grafana.
