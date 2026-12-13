# Tres capas en dos AZ. Lo que hace pública, privada o aislada a una subred es SU TABLA DE RUTAS:
#   publica -> 0.0.0.0/0 al Internet Gateway (ALB público y NAT)
#   app     -> 0.0.0.0/0 al NAT Gateway      (Swarm, Kafka, ALB interno, VPC Link, monitoreo)
#   datos   -> sin ruta por defecto          (RDS)

data "aws_availability_zones" "disponibles" {
  state = "available"
}

data "aws_ami" "al2023" {
  most_recent = true
  owners      = ["amazon"]

  filter {
    name   = "name"
    values = ["al2023-ami-2023.*-kernel-6.1-x86_64"]
  }
}

locals {
  nombre        = var.project_tag
  azs           = slice(data.aws_availability_zones.disponibles.names, 0, 2)
  public_cidrs  = [for i in range(2) : cidrsubnet(var.vpc_cidr, 8, i)]
  app_cidrs     = [for i in range(2) : cidrsubnet(var.vpc_cidr, 8, 10 + i)]
  datos_cidrs   = [for i in range(2) : cidrsubnet(var.vpc_cidr, 8, 20 + i)]
  param_prefijo = "/${var.project_tag}"
}

resource "aws_vpc" "principal" {
  cidr_block           = var.vpc_cidr
  enable_dns_support   = true
  enable_dns_hostnames = true
  tags                 = { Name = local.nombre }
}

resource "aws_internet_gateway" "principal" {
  vpc_id = aws_vpc.principal.id
  tags   = { Name = local.nombre }
}

resource "aws_subnet" "publica" {
  count             = 2
  vpc_id            = aws_vpc.principal.id
  cidr_block        = local.public_cidrs[count.index]
  availability_zone = local.azs[count.index]
  tags              = { Name = "${local.nombre}-publica-${count.index + 1}", Tier = "publica" }
}

resource "aws_subnet" "app" {
  count             = 2
  vpc_id            = aws_vpc.principal.id
  cidr_block        = local.app_cidrs[count.index]
  availability_zone = local.azs[count.index]
  tags              = { Name = "${local.nombre}-app-${count.index + 1}", Tier = "app" }
}

resource "aws_subnet" "datos" {
  count             = 2
  vpc_id            = aws_vpc.principal.id
  cidr_block        = local.datos_cidrs[count.index]
  availability_zone = local.azs[count.index]
  tags              = { Name = "${local.nombre}-datos-${count.index + 1}", Tier = "datos" }
}

resource "aws_eip" "nat" {
  domain = "vpc"
  tags   = { Name = "${local.nombre}-nat" }
}

# Un solo NAT (decisión D5): menor costo; si cae su AZ, las privadas pierden la salida a Internet.
resource "aws_nat_gateway" "principal" {
  allocation_id = aws_eip.nat.id
  subnet_id     = aws_subnet.publica[0].id
  tags          = { Name = local.nombre }
  depends_on    = [aws_internet_gateway.principal]
}

resource "aws_route_table" "publica" {
  vpc_id = aws_vpc.principal.id
  tags   = { Name = "${local.nombre}-publica" }
}

resource "aws_route_table" "app" {
  vpc_id = aws_vpc.principal.id
  tags   = { Name = "${local.nombre}-app" }
}

resource "aws_route_table" "datos" {
  vpc_id = aws_vpc.principal.id
  tags   = { Name = "${local.nombre}-datos" }
}

resource "aws_route" "publica_internet" {
  route_table_id         = aws_route_table.publica.id
  destination_cidr_block = "0.0.0.0/0"
  gateway_id             = aws_internet_gateway.principal.id
}

resource "aws_route" "app_salida" {
  route_table_id         = aws_route_table.app.id
  destination_cidr_block = "0.0.0.0/0"
  nat_gateway_id         = aws_nat_gateway.principal.id
}

resource "aws_route_table_association" "publica" {
  count          = 2
  subnet_id      = aws_subnet.publica[count.index].id
  route_table_id = aws_route_table.publica.id
}

resource "aws_route_table_association" "app" {
  count          = 2
  subnet_id      = aws_subnet.app[count.index].id
  route_table_id = aws_route_table.app.id
}

resource "aws_route_table_association" "datos" {
  count          = 2
  subnet_id      = aws_subnet.datos[count.index].id
  route_table_id = aws_route_table.datos.id
}

# S3 (capas de imágenes de ECR) sin pasar por el NAT. Los endpoints de interfaz (SSM, ecr.api, ecr.dkr) no se crean:
# ese tráfico sale por el NAT.
resource "aws_vpc_endpoint" "s3" {
  vpc_id            = aws_vpc.principal.id
  service_name      = "com.amazonaws.${var.aws_region}.s3"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [aws_route_table.app.id]
  tags              = { Name = "${local.nombre}-s3" }
}
