# Drenaje antes de terminar un worker: el ASG publica el evento, EventBridge ejecuta por SSM un documento en el
# MANAGER (drain solo se puede desde ahí) y el documento completa el hook cuando las tareas ya se movieron.

resource "aws_ssm_document" "drenaje" {
  name          = "${local.nombre}-drenar-worker"
  document_type = "Command"

  content = jsonencode({
    schemaVersion = "2.2"
    description   = "Drena un worker de Swarm, espera la reprogramacion y completa el lifecycle hook"
    parameters = {
      InstanceId = { type = "String", allowedPattern = "^i-[0-9a-f]+$" }
    }
    mainSteps = [{
      action = "aws:runShellScript"
      name   = "drenar"
      inputs = {
        timeoutSeconds = "840"
        runCommand = [
          "#!/bin/bash",
          "set -uo pipefail",
          "ID='{{ InstanceId }}'",
          "NODO=$(docker node ls -q --filter name=\"$ID\")",
          "if [ -n \"$NODO\" ]; then",
          "  docker node update --availability drain \"$NODO\"",
          "  for i in $(seq 1 30); do [ -z \"$(docker node ps \"$NODO\" --filter desired-state=running -q)\" ] && break; sleep 10; done",
          "  # Esperar a que las replicas vuelvan a estar completas en los demas nodos. Si no queda otro worker activo",
          "  # (destroy) no hay donde moverlas: no se espera, o Terraform agota su plazo borrando el grupo.",
          "  if docker node ls --filter role=worker --format '{{.Status}} {{.Availability}}' | grep -q 'Ready Active'; then",
          "    for i in $(seq 1 30); do docker service ls | awk 'NR>1{split($4,r,\"/\"); if(r[1]!=r[2]) f=1} END{exit f}' && break; sleep 10; done",
          "  fi",
          "fi",
          "aws autoscaling complete-lifecycle-action --region ${var.aws_region} --lifecycle-hook-name ${local.hook_terminacion} --auto-scaling-group-name ${local.asg_nombre} --instance-id \"$ID\" --lifecycle-action-result CONTINUE",
          "# Quitar el nodo de la lista cuando la instancia ya se apago.",
          "for i in $(seq 1 30); do docker node rm \"$NODO\" 2>/dev/null && break; sleep 10; done",
        ]
      }
    }]
  })
}

resource "aws_cloudwatch_event_rule" "terminacion" {
  name = "${local.nombre}-worker-terminando"
  event_pattern = jsonencode({
    source      = ["aws.autoscaling"]
    detail-type = ["EC2 Instance-terminate Lifecycle Action"]
    detail      = { AutoScalingGroupName = [local.asg_nombre] }
  })
}

resource "aws_iam_role" "eventos" {
  count = var.events_role_arn == "" ? 1 : 0
  name  = "${local.nombre}-eventos"
  assume_role_policy = jsonencode({
    Version   = "2012-10-17"
    Statement = [{ Effect = "Allow", Principal = { Service = "events.amazonaws.com" }, Action = "sts:AssumeRole" }]
  })
}

resource "aws_iam_role_policy" "eventos" {
  count = var.events_role_arn == "" ? 1 : 0
  name  = "drenaje"
  role  = aws_iam_role.eventos[0].id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = "ssm:SendCommand"
      Resource = [aws_ssm_document.drenaje.arn, aws_instance.manager.arn]
    }]
  })
}

resource "aws_cloudwatch_event_target" "drenaje" {
  rule     = aws_cloudwatch_event_rule.terminacion.name
  arn      = aws_ssm_document.drenaje.arn
  role_arn = var.events_role_arn != "" ? var.events_role_arn : aws_iam_role.eventos[0].arn

  run_command_targets {
    key    = "InstanceIds"
    values = [aws_instance.manager.id]
  }

  input_transformer {
    input_paths    = { instancia = "$.detail.EC2InstanceId" }
    input_template = "{\"InstanceId\":[<instancia>]}"
  }
}
