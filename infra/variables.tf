variable "aws_profile" {
  description = "Perfil local de AWS CLI (null = variables de entorno)."
  type        = string
  default     = null
}

variable "aws_region" {
  type    = string
  default = "us-east-1"
}

variable "project_tag" {
  description = "Prefijo de nombres, tags y Parameter Store (/<project_tag>)."
  type        = string
  default     = "examen"

  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{1,18}[a-z0-9]$", var.project_tag))
    error_message = "Minúsculas, números y guiones, de 3 a 20 caracteres (los nombres de ALB tienen límite)."
  }
}

variable "vpc_cidr" {
  type    = string
  default = "10.20.0.0/16"
}

variable "entra_tenant_id" {
  description = "GUID del tenant de Entra ID (docs/entra-id.md)."
  type        = string
}

variable "entra_api_client_id" {
  description = "Client id de ventas-api: es el audience del authorizer."
  type        = string
}

variable "entra_spa_client_id" {
  description = "Client id de ventas-spa (lo usa el frontend)."
  type        = string
}

variable "instance_profile_name" {
  description = <<-EOT
    Instance profile EXISTENTE para todas las EC2 (cuentas de laboratorio que no dejan crear IAM, p. ej.
    "LabInstanceProfile"). Vacío = Terraform crea un rol de mínimo privilegio por función (criterio ASG-05).
  EOT
  type        = string
  default     = ""
}

variable "events_role_arn" {
  description = "Rol EXISTENTE para que EventBridge ejecute el drenaje por SSM. Vacío = lo crea Terraform."
  type        = string
  default     = ""
}

variable "enable_cloudfront" {
  description = "HTTPS para el frontend con el dominio *.cloudfront.net (decisión D4: Entra ID no admite http fuera de localhost)."
  type        = bool
  default     = true
}

variable "cors_extra_origins" {
  description = "Orígenes adicionales que API Gateway acepta (p. ej. http://localhost:5173 para probar la SPA local)."
  type        = list(string)
  default     = []
}

variable "manager_instance_type" {
  type    = string
  default = "t3.small"
}

variable "worker_instance_type" {
  description = "Cada worker debe poder alojar 2 réplicas de cada servicio (~2,6 GB de reservas)."
  type        = string
  default     = "t3.medium"
}

variable "kafka_instance_type" {
  type    = string
  default = "t3.small"
}

variable "monitoring_instance_type" {
  type    = string
  default = "t3.small"
}

variable "db_instance_class" {
  type    = string
  default = "db.t3.micro"
}

variable "db_storage_type" {
  description = "gp3 en una cuenta normal; los laboratorios de AWS Academy solo admiten gp2 en RDS."
  type        = string
  default     = "gp3"
}

variable "worker_min_size" {
  type    = number
  default = 1
}

variable "worker_desired_capacity" {
  type    = number
  default = 1
}

variable "worker_max_size" {
  type    = number
  default = 2
}
