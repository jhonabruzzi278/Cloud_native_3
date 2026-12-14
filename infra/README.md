# Infraestructura en AWS (F4–F6)

Terraform parte del laboratorio [`aws-docker-swarm-lab`](https://github.com/franciscobrioneslavados/aws-docker-swarm-lab)
y lo extiende. **Estado: desplegado y probado en un laboratorio AWS Academy el 13-12-2026, y destruido ese mismo día** (sin CloudFront), con login real de Entra ID
contra API Gateway. Evidencia en [evidencias/](evidencias): capturas en
[consola/](evidencias/consola/README.md) y salidas en `aws-despliegue.txt`, `aws-scale-out.txt` y `aws-scale-in.txt`.

```
Internet ─▶ CloudFront (HTTPS) ─▶ ALB público ─▶ :8080 front ┐
SPA ─▶ API Gateway (JWT Entra ID) ─▶ VPC Link ─▶ ALB interno ─▶ :8081 bff ─▶ crud ─▶ RDS (subred de datos)
                                                              └─ Swarm: manager fijo + ASG 1..2 workers
                                                 crud, ms-validador, ms-negocio ─▶ Kafka (2 EC2, 2 AZ)
                                                 Alloy ─▶ EC2 monitoreo (Prometheus, Loki, Grafana)
```

| Archivo | Qué crea |
| --- | --- |
| `network.tf` | VPC, 3 capas en 2 AZ (pública→IGW, app→NAT, datos sin ruta por defecto), endpoint S3 |
| `security.tf` | La matriz de seguridad como datos: 16 reglas de ingreso, ninguna por SSH |
| `iam.tf` | Un rol por función con mínimo privilegio (o un perfil existente) |
| `data.tf` | RDS PostgreSQL 16 privado y 5 repositorios ECR inmutables |
| `kafka.tf` | 2 EC2 con EBS aparte; ZooKeeper en la primera; crea los tópicos |
| `swarm.tf` · `termination.tf` | Manager, ASG con hooks de lanzamiento y terminación, drenaje por EventBridge + SSM |
| `alb.tf` · `apigateway.tf` · `cloudfront.tf` | Balanceadores, HTTP API con authorizer y scopes por ruta, HTTPS |
| `monitoring.tf` | EC2 privada de observabilidad |
| `../stack.yml` · `alloy/` | Los servicios de Swarm y la recolección de logs y métricas |

## Antes de empezar

- Terraform ≥ 1.7, AWS CLI v2, Session Manager plugin, Docker.
- El registro de Entra ID ([docs/entra-id.md](../docs/entra-id.md)): tres GUID.
- Si la cuenta **no** permite crear IAM: `instance_profile_name` y `events_role_arn` en `terraform.tfvars`. Ese perfil
  necesita SSM, Parameter Store, ECR, Secrets Manager y `autoscaling:CompleteLifecycleAction`.

## Desplegar

```powershell
cd infra
Copy-Item terraform.tfvars.example terraform.tfvars   # completar
terraform init
terraform test
terraform plan -out tfplan
terraform apply tfplan
```

Luego, desde la raíz del repo (con el mismo perfil en `$env:AWS_PROFILE`):

1. Agregar el output `entra_redirect_uri` a la app `ventas-spa` en Entra ID.
2. `.\infra\scripts\publicar-imagenes.ps1` (exige el código de los cinco servicios sin cambios sin commit).
3. `.\infra\scripts\desplegar.ps1`
4. `.\infra\scripts\verificar-red.ps1` y `.\infra\scripts\verificar-sg.ps1` → `evidencias/`.

Para entrar a un nodo: `terraform output ssm_manager_command`. Grafana: `terraform output grafana_port_forward_command`
y abrir http://localhost:3000 (la clave está en `/root/grafana-admin` de la EC2 de monitoreo). Diagnóstico de arranque:
`/var/log/user-data.log`.

## Probar el autoscaling (ASG-01 a ASG-03)

```powershell
aws autoscaling set-desired-capacity --auto-scaling-group-name examen-workers --desired-capacity 2
aws autoscaling describe-scaling-activities --auto-scaling-group-name examen-workers --max-items 3
```

En el manager: `docker node ls`, `docker service ps examen_ms-negocio`, `docker service update --force examen_ms-negocio`.
Volver a `--desired-capacity 1` y comprobar que el nodo se drena y desaparece.

## Costo aproximado y apagado

Estimación propia con precios de lista de `us-east-1`; **confírmenla** en la calculadora de AWS.

| Recurso | USD/hora aprox. |
| --- | ---: |
| 5 EC2 (t3.small ×4, t3.medium ×1) | 0,13 |
| NAT Gateway (más tráfico) | 0,05 |
| 2 ALB | 0,05 |
| RDS db.t3.micro, EBS, IP públicas | 0,05 |
| **Total** (1 worker) | **≈ 0,28** (≈ 7 USD/día) |

Al terminar cada sesión: `terraform destroy` (puede tardar ~15 min por el hook de terminación). Después revisar que no
queden volúmenes, IP elásticas ni *log groups*.

## Probar `stack.yml` sin AWS

`infra/local/probar-stack.ps1` lo despliega en un Swarm de un nodo con Kafka, PostgreSQL, Prometheus y Loki locales
(`local/stack.local.yml`) y deja [evidencias/stack-local.txt](evidencias/stack-local.txt). Ver requisitos en la
cabecera del script.

## Decisiones aplicadas aquí

- **D4 (pendiente de confirmar):** CloudFront para HTTPS; se desactiva con `enable_cloudfront = false`. Los laboratorios de
  AWS Academy **no permiten CloudFront**: ahí el frontend del ALB queda en HTTP y el login con Entra se hace con la SPA
  en `http://localhost:5173` contra la API de AWS (`cors_extra_origins`).
- **D5:** un NAT y endpoint de S3; sin endpoints de interfaz.
- **D6 (falta el dato):** cuenta, perfil y, si aplica, instance profile.
- **D8:** Alloy. Logs: agente `global`. Métricas: **una** réplica (un agente global duplicaría cada serie).
- El ASG usa chequeo de salud `EC2`, no `ELB`: los targets no están sanos hasta desplegar el stack.
