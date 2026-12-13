output "frontend_url" {
  value = local.frontend_url
}

output "entra_redirect_uri" {
  description = "Agregar en la app ventas-spa de Entra ID (plataforma SPA)."
  value       = "${local.frontend_url}/redirect.html"
}

output "api_url" {
  value = aws_apigatewayv2_api.ventas.api_endpoint
}

output "alb_interno_dns" {
  value = aws_lb.interno.dns_name
}

output "ecr_registro" {
  value = "${local.cuenta}.dkr.ecr.${var.aws_region}.amazonaws.com/${local.nombre}"
}

output "rds_endpoint" {
  value = aws_db_instance.principal.address
}

output "rds_secret_arn" {
  value = aws_db_instance.principal.master_user_secret[0].secret_arn
}

output "kafka_bootstrap" {
  value = local.kafka_bootstrap
}

output "kafka_instance_ids" {
  value = aws_instance.kafka[*].id
}

output "manager_instance_id" {
  value = aws_instance.manager.id
}

output "monitoreo_instance_id" {
  value = aws_instance.monitoreo.id
}

output "monitoreo_ip" {
  value = aws_instance.monitoreo.private_ip
}

output "worker_asg_name" {
  value = aws_autoscaling_group.workers.name
}

output "vpc_id" {
  value = aws_vpc.principal.id
}

output "aws_region" {
  value = var.aws_region
}

output "project_tag" {
  value = var.project_tag
}

output "entra" {
  value = {
    tenant_id     = var.entra_tenant_id
    api_client_id = var.entra_api_client_id
    spa_client_id = var.entra_spa_client_id
  }
}

output "ssm_manager_command" {
  value = "aws ssm start-session --region ${var.aws_region} --target ${aws_instance.manager.id}"
}

output "grafana_port_forward_command" {
  value = "aws ssm start-session --region ${var.aws_region} --target ${aws_instance.monitoreo.id} --document-name AWS-StartPortForwardingSession --parameters portNumber=3000,localPortNumber=3000"
}

output "matriz_seguridad" {
  description = "Reglas de ingreso esperadas; scripts/verificar-sg.ps1 las compara con lo que hay en AWS."
  value       = [for k, r in local.ingreso : { regla = k, destino = r.destino, origen = r.origen, puerto = r.puerto, protocolo = r.protocolo }]
}
