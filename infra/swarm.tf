# Un manager fijo FUERA del ASG y un ASG de workers (1 inicial, máximo 2) con hook de lanzamiento y de terminación.

resource "aws_instance" "manager" {
  ami                    = data.aws_ami.al2023.id
  instance_type          = var.manager_instance_type
  subnet_id              = aws_subnet.app[0].id
  vpc_security_group_ids = [aws_security_group.este["swarm"].id]
  iam_instance_profile   = local.perfil["manager"]

  user_data = replace(templatefile("${path.module}/user_data/manager.sh.tftpl", {
    region  = var.aws_region
    prefijo = local.param_prefijo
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

  tags = { Name = "${local.nombre}-manager" }

  # Al arrancar publica el token en Parameter Store: necesita su política ya creada.
  depends_on = [aws_route.app_salida, aws_route_table_association.app, aws_iam_role_policy.manager, aws_iam_role_policy_attachment.ssm]
}

resource "aws_launch_template" "worker" {
  name_prefix            = "${local.nombre}-worker-"
  image_id               = data.aws_ami.al2023.id
  instance_type          = var.worker_instance_type
  vpc_security_group_ids = [aws_security_group.este["swarm"].id]
  update_default_version = true

  user_data = base64encode(replace(templatefile("${path.module}/user_data/worker.sh.tftpl", {
    region  = var.aws_region
    prefijo = local.param_prefijo
    asg     = local.asg_nombre
    hook    = local.hook_lanzamiento
  }), "\r\n", "\n"))

  iam_instance_profile {
    name = local.perfil["worker"]
  }

  # Métricas cada 1 minuto (no cada 5): la alarma de CPU reacciona antes.
  monitoring {
    enabled = true
  }

  # IMDSv2; salto 1 para que los contenedores no alcancen las credenciales de la instancia.
  metadata_options {
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }

  block_device_mappings {
    device_name = "/dev/xvda"
    ebs {
      encrypted             = true
      volume_type           = "gp3"
      volume_size           = 20
      delete_on_termination = true
    }
  }

  tag_specifications {
    resource_type = "instance"
    tags          = { Name = "${local.nombre}-worker", Role = "swarm-worker", Project = var.project_tag }
  }
}

locals {
  hook_lanzamiento  = "${var.project_tag}-worker-launch"
  hook_terminacion  = "${var.project_tag}-worker-drain"
  warmup_segundos   = 300
  cooldown_segundos = 300
}

resource "aws_autoscaling_group" "workers" {
  name                = local.asg_nombre
  min_size            = var.worker_min_size
  desired_capacity    = var.worker_desired_capacity
  max_size            = var.worker_max_size
  vpc_zone_identifier = aws_subnet.app[*].id
  target_group_arns   = [aws_lb_target_group.front.arn, aws_lb_target_group.bff.arn]

  # EC2 y no ELB: los targets quedan unhealthy hasta que se despliega el stack y el ASG no debe reemplazar por eso.
  health_check_type         = "EC2"
  health_check_grace_period = 300
  default_cooldown          = local.cooldown_segundos
  default_instance_warmup   = local.warmup_segundos
  wait_for_capacity_timeout = "20m"

  launch_template {
    id      = aws_launch_template.worker.id
    version = aws_launch_template.worker.latest_version
  }

  # initial_lifecycle_hook: el hook existe ANTES de la primera instancia. No pasa a InService hasta que el propio
  # worker confirma que se unió (CONTINUE); si falla o no responde, se descarta (ABANDON).
  initial_lifecycle_hook {
    name                 = local.hook_lanzamiento
    lifecycle_transition = "autoscaling:EC2_INSTANCE_LAUNCHING"
    heartbeat_timeout    = 900
    default_result       = "ABANDON"
  }

  initial_lifecycle_hook {
    name                 = local.hook_terminacion
    lifecycle_transition = "autoscaling:EC2_INSTANCE_TERMINATING"
    heartbeat_timeout    = 900
    default_result       = "CONTINUE"
  }

  tag {
    key                 = "Project"
    value               = var.project_tag
    propagate_at_launch = true
  }

  depends_on = [
    aws_instance.manager, aws_route.app_salida, aws_route_table_association.app, aws_iam_role_policy.worker,
    aws_cloudwatch_event_target.drenaje,
  ]
}

resource "aws_autoscaling_policy" "cpu" {
  name                      = "${local.nombre}-worker-cpu"
  policy_type               = "TargetTrackingScaling"
  autoscaling_group_name    = aws_autoscaling_group.workers.name
  estimated_instance_warmup = local.warmup_segundos

  target_tracking_configuration {
    target_value = 50
    predefined_metric_specification {
      predefined_metric_type = "ASGAverageCPUUtilization"
    }
  }
}
