# Matriz de seguridad (plan, F4): todo ingreso que no esté en local.ingreso queda denegado. No hay regla 22: se entra
# con SSM Session Manager.

locals {
  grupos = {
    alb_publico = "ALB publico del frontend"
    alb_interno = "ALB interno del BFF"
    vpc_link    = "VPC Link de API Gateway"
    swarm       = "Nodos Docker Swarm"
    kafka       = "Brokers Kafka y ZooKeeper"
    rds         = "PostgreSQL"
    monitoreo   = "Prometheus, Loki y Grafana"
  }

  # origen = otro SG de local.grupos, o "cloudfront" / "internet".
  ingreso = {
    "web-a-alb"           = { destino = "alb_publico", origen = var.enable_cloudfront ? "cloudfront" : "internet", puerto = 80, protocolo = "tcp" }
    "alb-a-front"         = { destino = "swarm", origen = "alb_publico", puerto = 8080, protocolo = "tcp" }
    "vpclink-a-alb"       = { destino = "alb_interno", origen = "vpc_link", puerto = 80, protocolo = "tcp" }
    "alb-interno-a-bff"   = { destino = "swarm", origen = "alb_interno", puerto = 8081, protocolo = "tcp" }
    "swarm-control"       = { destino = "swarm", origen = "swarm", puerto = 2377, protocolo = "tcp" }
    "swarm-gossip-tcp"    = { destino = "swarm", origen = "swarm", puerto = 7946, protocolo = "tcp" }
    "swarm-gossip-udp"    = { destino = "swarm", origen = "swarm", puerto = 7946, protocolo = "udp" }
    "swarm-overlay"       = { destino = "swarm", origen = "swarm", puerto = 4789, protocolo = "udp" }
    "swarm-a-kafka"       = { destino = "kafka", origen = "swarm", puerto = 9092, protocolo = "tcp" }
    "kafka-replicacion"   = { destino = "kafka", origen = "kafka", puerto = 9092, protocolo = "tcp" }
    "kafka-zookeeper"     = { destino = "kafka", origen = "kafka", puerto = 2181, protocolo = "tcp" }
    "monitoreo-jmx-kafka" = { destino = "kafka", origen = "monitoreo", puerto = 9404, protocolo = "tcp" }
    "monitoreo-jmx-zk"    = { destino = "kafka", origen = "monitoreo", puerto = 9405, protocolo = "tcp" }
    "swarm-a-rds"         = { destino = "rds", origen = "swarm", puerto = 5432, protocolo = "tcp" }
    "alloy-a-prometheus"  = { destino = "monitoreo", origen = "swarm", puerto = 9090, protocolo = "tcp" }
    "alloy-a-loki"        = { destino = "monitoreo", origen = "swarm", puerto = 3100, protocolo = "tcp" }
  }

  # Salida: los nodos salen por el NAT; los balanceadores y el VPC Link solo hacia su destino; RDS no inicia nada.
  salida_libre = toset(["swarm", "kafka", "monitoreo"])
  salida_dirigida = {
    "alb-publico-front" = { origen = "alb_publico", destino = "swarm", puerto = 8080 }
    "alb-interno-bff"   = { origen = "alb_interno", destino = "swarm", puerto = 8081 }
    "vpclink-alb"       = { origen = "vpc_link", destino = "alb_interno", puerto = 80 }
  }
}

data "aws_ec2_managed_prefix_list" "cloudfront" {
  count = var.enable_cloudfront ? 1 : 0
  name  = "com.amazonaws.global.cloudfront.origin-facing"
}

resource "aws_security_group" "este" {
  for_each    = local.grupos
  name        = "${local.nombre}-${replace(each.key, "_", "-")}"
  description = each.value
  vpc_id      = aws_vpc.principal.id
  tags        = { Name = "${local.nombre}-${replace(each.key, "_", "-")}" }
}

resource "aws_vpc_security_group_ingress_rule" "matriz" {
  for_each          = local.ingreso
  security_group_id = aws_security_group.este[each.value.destino].id
  description       = each.key
  ip_protocol       = each.value.protocolo
  from_port         = each.value.puerto
  to_port           = each.value.puerto

  referenced_security_group_id = contains(keys(local.grupos), each.value.origen) ? aws_security_group.este[each.value.origen].id : null
  cidr_ipv4                    = each.value.origen == "internet" ? "0.0.0.0/0" : null
  prefix_list_id               = each.value.origen == "cloudfront" ? one(data.aws_ec2_managed_prefix_list.cloudfront[*].id) : null
}

resource "aws_vpc_security_group_egress_rule" "libre" {
  for_each          = local.salida_libre
  security_group_id = aws_security_group.este[each.key].id
  ip_protocol       = "-1"
  cidr_ipv4         = "0.0.0.0/0"
}

resource "aws_vpc_security_group_egress_rule" "dirigida" {
  for_each                     = local.salida_dirigida
  security_group_id            = aws_security_group.este[each.value.origen].id
  referenced_security_group_id = aws_security_group.este[each.value.destino].id
  ip_protocol                  = "tcp"
  from_port                    = each.value.puerto
  to_port                      = each.value.puerto
}
