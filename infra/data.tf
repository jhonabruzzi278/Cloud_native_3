# Persistencia y registro de imágenes.

resource "aws_db_subnet_group" "principal" {
  name       = "${local.nombre}-datos"
  subnet_ids = aws_subnet.datos[*].id
}

resource "aws_db_instance" "principal" {
  identifier     = "${local.nombre}-ventas"
  engine         = "postgres"
  engine_version = "16"
  instance_class = var.db_instance_class

  allocated_storage = 20
  storage_type      = var.db_storage_type
  storage_encrypted = true

  db_name  = "ventas"
  username = "ventas"
  # La clave la genera y guarda RDS en Secrets Manager: no pasa por Terraform ni queda en el state.
  manage_master_user_password = true

  db_subnet_group_name   = aws_db_subnet_group.principal.name
  vpc_security_group_ids = [aws_security_group.este["rds"].id]
  publicly_accessible    = false
  multi_az               = false

  backup_retention_period = 7
  # Cuenta académica: se puede destruir sin snapshot final.
  skip_final_snapshot = true
  deletion_protection = false
  apply_immediately   = true
}

resource "aws_ecr_repository" "servicio" {
  for_each             = toset(["frontend", "bff", "crud", "ms-validador", "ms-negocio"])
  name                 = "${local.nombre}/${each.key}"
  image_tag_mutability = "IMMUTABLE"
  force_delete         = true

  image_scanning_configuration {
    scan_on_push = true
  }
}
