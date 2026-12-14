# Pruebas sin cuenta de AWS (proveedor simulado): comprueban el DISEÑO que declara el código, no que AWS lo acepte.
#   terraform test

mock_provider "aws" {
  mock_data "aws_availability_zones" {
    defaults = { names = ["us-east-1a", "us-east-1b", "us-east-1c"] }
  }
  mock_data "aws_caller_identity" {
    defaults = { account_id = "111111111111" }
  }
  mock_data "aws_ami" {
    defaults = { id = "ami-0123456789abcdef0" }
  }
  mock_resource "aws_lb" {
    defaults = { arn = "arn:aws:elasticloadbalancing:us-east-1:111111111111:loadbalancer/app/x/1111", dns_name = "alb.example.test" }
  }
  mock_resource "aws_lb_target_group" {
    defaults = { arn = "arn:aws:elasticloadbalancing:us-east-1:111111111111:targetgroup/x/1111" }
  }
  mock_resource "aws_lb_listener" {
    defaults = { arn = "arn:aws:elasticloadbalancing:us-east-1:111111111111:listener/app/x/1111/2222" }
  }
  mock_resource "aws_cloudfront_distribution" {
    defaults = { domain_name = "d111.cloudfront.example.test" }
  }
  mock_resource "aws_db_instance" {
    defaults = {
      address            = "db.example.test"
      master_user_secret = [{ secret_arn = "arn:aws:secretsmanager:us-east-1:111111111111:secret:rds-1111", kms_key_id = "k", secret_status = "active" }]
    }
  }
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::111111111111:role/x" }
  }
  mock_resource "aws_ecr_repository" {
    defaults = { arn = "arn:aws:ecr:us-east-1:111111111111:repository/x" }
  }
  mock_resource "aws_ssm_document" {
    defaults = { arn = "arn:aws:ssm:us-east-1:111111111111:document/x" }
  }
  mock_resource "aws_instance" {
    defaults = { arn = "arn:aws:ec2:us-east-1:111111111111:instance/i-0123456789abcdef0" }
  }
  mock_resource "aws_cloudwatch_log_group" {
    defaults = { arn = "arn:aws:logs:us-east-1:111111111111:log-group:x" }
  }
  mock_resource "aws_launch_template" {
    defaults = { id = "lt-0123456789abcdef0", latest_version = 1 }
  }
}

variables {
  entra_tenant_id     = "00000000-0000-0000-0000-000000000001"
  entra_api_client_id = "00000000-0000-0000-0000-000000000003"
  entra_spa_client_id = "00000000-0000-0000-0000-000000000002"
  # Valores fijos: terraform test también lee terraform.tfvars y no debe depender de él.
  instance_profile_name = ""
  events_role_arn       = ""
  enable_cloudfront     = true
  cors_extra_origins    = []
}

run "red_por_capas" {
  command = apply

  assert {
    condition     = aws_route.publica_internet.gateway_id == aws_internet_gateway.principal.id && aws_route.publica_internet.route_table_id == aws_route_table.publica.id
    error_message = "INF-01: la tabla pública debe salir por el Internet Gateway."
  }
  assert {
    condition     = aws_route.app_salida.nat_gateway_id == aws_nat_gateway.principal.id && aws_route.app_salida.route_table_id == aws_route_table.app.id
    error_message = "INF-01: la tabla de aplicación debe salir por el NAT."
  }
  assert {
    condition     = alltrue([for r in [aws_route.publica_internet, aws_route.app_salida] : r.route_table_id != aws_route_table.datos.id])
    error_message = "INF-01: la tabla de datos no debe tener ruta por defecto."
  }
  assert {
    condition     = alltrue([for a in aws_route_table_association.datos : a.route_table_id == aws_route_table.datos.id])
    error_message = "INF-01: las subredes de datos deben usar su propia tabla."
  }
  assert {
    condition     = length(distinct(aws_subnet.datos[*].availability_zone)) == 2 && length(distinct(aws_subnet.app[*].availability_zone)) == 2
    error_message = "Cada capa necesita dos AZ."
  }
}

run "seguridad_minima" {
  command = apply

  assert {
    condition     = alltrue([for r in aws_vpc_security_group_ingress_rule.matriz : r.from_port != 22 && r.to_port != 22])
    error_message = "INF-06: no puede haber SSH."
  }
  assert {
    condition     = alltrue([for r in aws_vpc_security_group_ingress_rule.matriz : r.cidr_ipv4 != "0.0.0.0/0"])
    error_message = "INF-03: con CloudFront ningún ingreso viene de 0.0.0.0/0."
  }
  assert {
    condition     = alltrue([for k, r in local.ingreso : contains(keys(local.grupos), r.origen) if r.destino != "alb_publico"])
    error_message = "GW-05: fuera del ALB público, todo origen debe ser otro grupo de seguridad."
  }
  assert {
    condition     = [for r in local.ingreso : r.origen if r.puerto == 8081] == ["alb_interno"]
    error_message = "El puerto del BFF solo se alcanza desde el ALB interno."
  }
  assert {
    condition     = aws_db_instance.principal.publicly_accessible == false && aws_db_instance.principal.storage_encrypted && aws_db_instance.principal.backup_retention_period == 7 && aws_db_instance.principal.manage_master_user_password
    error_message = "INF-04: RDS privado, cifrado, con backups y clave en Secrets Manager."
  }
  assert {
    condition     = toset(aws_db_subnet_group.principal.subnet_ids) == toset(aws_subnet.datos[*].id)
    error_message = "INF-04: RDS va en las subredes de datos."
  }
}

run "kafka_y_swarm" {
  command = apply

  assert {
    condition     = aws_instance.kafka[0].subnet_id != aws_instance.kafka[1].subnet_id
    error_message = "INF-05: los brokers van en AZ distintas."
  }
  assert {
    condition = alltrue([for i in aws_instance.kafka : alltrue([for v in [
      "KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=2", "KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR=2",
      "KAFKA_TRANSACTION_STATE_LOG_MIN_ISR=1", "KAFKA_DEFAULT_REPLICATION_FACTOR=2", "KAFKA_MIN_INSYNC_REPLICAS=1",
      "KAFKA_AUTO_CREATE_TOPICS_ENABLE=false",
    ] : strcontains(i.user_data, v)])])
    error_message = "INF-05: falta configuración de replicación en algún broker."
  }
  assert {
    condition     = strcontains(aws_instance.kafka[0].user_data, "ventas-validadas") && !strcontains(aws_instance.kafka[1].user_data, "ventas-validadas")
    error_message = "Los tópicos se crean una vez, desde kafka-01."
  }
  assert {
    condition     = length(aws_instance.kafka[0].user_data) < 16384
    error_message = "El user-data supera el límite de EC2."
  }
  assert {
    condition     = one([for h in aws_autoscaling_group.workers.initial_lifecycle_hook : h.default_result if h.lifecycle_transition == "autoscaling:EC2_INSTANCE_LAUNCHING"]) == "ABANDON"
    error_message = "ASG-01: una instancia que no confirma su unión se descarta."
  }
  assert {
    condition     = aws_autoscaling_group.workers.min_size == 1 && aws_autoscaling_group.workers.max_size == 2 && aws_autoscaling_group.workers.default_instance_warmup == 300
    error_message = "ASG-04: 1 a 2 workers con warm-up."
  }
  assert {
    condition     = strcontains(aws_ssm_document.drenaje.content, "--availability drain")
    error_message = "ASG-03: el worker se drena antes de terminar."
  }
  assert {
    condition     = length(aws_iam_role.ec2) == 3
    error_message = "ASG-05: un rol por función."
  }
}

run "api_gateway" {
  command = apply

  assert {
    condition = toset(keys(local.rutas)) == toset(flatten([
      for ruta, ops in yamldecode(file("../services/bff/src/main/resources/openapi-bff.yaml")).paths :
      [for metodo, op in ops : "${upper(metodo)} ${ruta}"]
    ]))
    error_message = "Las rutas de API Gateway deben ser exactamente las del contrato OpenAPI del BFF."
  }
  assert {
    condition = alltrue(flatten([
      for ruta, ops in yamldecode(file("../services/bff/src/main/resources/openapi-bff.yaml")).paths :
      [for metodo, op in ops : local.rutas["${upper(metodo)} ${ruta}"] == op.security[0].entra[0]]
    ]))
    error_message = "GW-02: cada ruta exige el mismo scope que el contrato."
  }
  assert {
    condition     = alltrue([for r in aws_apigatewayv2_route.bff : r.authorization_type == "JWT"])
    error_message = "Ninguna ruta puede quedar sin authorizer."
  }
  assert {
    condition     = one(aws_apigatewayv2_authorizer.entra.jwt_configuration).issuer == "https://login.microsoftonline.com/00000000-0000-0000-0000-000000000001/v2.0"
    error_message = "GW-02: issuer v2 del tenant."
  }
  assert {
    condition     = one(aws_apigatewayv2_authorizer.entra.jwt_configuration).audience == toset(["00000000-0000-0000-0000-000000000003"])
    error_message = "GW-02: audience = client id de la API."
  }
  assert {
    condition     = aws_lb.interno.internal && startswith(output.frontend_url, "https://")
    error_message = "ALB interno para el BFF y frontend con HTTPS."
  }
}

run "cuenta_de_laboratorio_sin_cloudfront" {
  command = apply

  variables {
    instance_profile_name = "LabInstanceProfile"
    events_role_arn       = "arn:aws:iam::111111111111:role/LabRole"
    enable_cloudfront     = false
  }

  assert {
    condition     = length(aws_iam_role.ec2) == 0 && length(aws_iam_role.eventos) == 0 && aws_instance.manager.iam_instance_profile == "LabInstanceProfile"
    error_message = "Con un perfil existente no se crea IAM."
  }
  assert {
    condition     = [for k, r in aws_vpc_security_group_ingress_rule.matriz : k if r.cidr_ipv4 == "0.0.0.0/0"] == ["web-a-alb"]
    error_message = "Sin CloudFront, lo único abierto a Internet es el puerto 80 del ALB público."
  }
  assert {
    condition     = startswith(output.frontend_url, "http://") && length(aws_cloudfront_distribution.front) == 0
    error_message = "Sin CloudFront el frontend es el DNS del ALB."
  }
}
