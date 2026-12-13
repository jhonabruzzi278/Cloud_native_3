# Dos brokers en EC2 dedicadas, en AZ distintas. kafka-01 además corre el ZooKeeper único (según el diagrama del
# encargo). Los datos viven en un volumen EBS aparte: sobreviven al reinicio y al reemplazo de la instancia.

locals {
  kafka_ips       = [for i in range(2) : cidrhost(local.app_cidrs[i], 10)]
  kafka_bootstrap = join(",", [for ip in local.kafka_ips : "${ip}:9092"])
}

resource "aws_ebs_volume" "kafka" {
  count             = 2
  availability_zone = local.azs[count.index]
  size              = 20
  type              = "gp3"
  encrypted         = true
  tags              = { Name = "${local.nombre}-kafka-0${count.index + 1}-datos" }
}

resource "aws_instance" "kafka" {
  count                  = 2
  ami                    = data.aws_ami.al2023.id
  instance_type          = var.kafka_instance_type
  subnet_id              = aws_subnet.app[count.index].id
  private_ip             = local.kafka_ips[count.index]
  vpc_security_group_ids = [aws_security_group.este["kafka"].id]
  iam_instance_profile   = local.perfil["basico"]

  user_data = replace(templatefile("${path.module}/user_data/kafka.sh.tftpl", {
    nodo       = count.index + 1
    ip_propia  = local.kafka_ips[count.index]
    ips        = local.kafka_ips
    volumen_id = replace(aws_ebs_volume.kafka[count.index].id, "-", "")
    topicos    = replace(file("${path.module}/../services/scripts/crear-topicos.sh"), "\r\n", "\n")
  }), "\r\n", "\n")
  user_data_replace_on_change = true

  metadata_options {
    http_tokens = "required"
  }

  root_block_device {
    encrypted   = true
    volume_type = "gp3"
    volume_size = 12
  }

  tags = { Name = "${local.nombre}-kafka-0${count.index + 1}" }

  depends_on = [aws_route.app_salida, aws_route_table_association.app]
}

resource "aws_volume_attachment" "kafka" {
  count       = 2
  device_name = "/dev/sdf"
  volume_id   = aws_ebs_volume.kafka[count.index].id
  instance_id = aws_instance.kafka[count.index].id
}
