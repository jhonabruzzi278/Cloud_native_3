# Prometheus, Loki y Grafana en una EC2 privada. Grafana solo se abre por port forwarding de SSM (INF-09).

resource "aws_instance" "monitoreo" {
  ami                    = data.aws_ami.al2023.id
  instance_type          = var.monitoring_instance_type
  subnet_id              = aws_subnet.app[0].id
  vpc_security_group_ids = [aws_security_group.este["monitoreo"].id]
  iam_instance_profile   = local.perfil["basico"]

  user_data = replace(templatefile("${path.module}/user_data/monitoring.sh.tftpl", {
    kafka_ips = local.kafka_ips
    loki      = replace(file("${path.module}/../monitoring/monitoring/loki.yaml"), "\r\n", "\n")
  }), "\r\n", "\n")
  user_data_replace_on_change = true

  metadata_options {
    http_tokens = "required"
  }

  root_block_device {
    encrypted   = true
    volume_type = "gp3"
    volume_size = 20
  }

  tags = { Name = "${local.nombre}-monitoreo" }

  depends_on = [aws_route.app_salida, aws_route_table_association.app]
}
