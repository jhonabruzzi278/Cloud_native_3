# Un rol por función, con lo mínimo (ASG-05). Si la cuenta no permite crear IAM, definir instance_profile_name.

data "aws_caller_identity" "actual" {}

locals {
  crear_roles = var.instance_profile_name == ""
  cuenta      = data.aws_caller_identity.actual.account_id
  asg_nombre  = "${var.project_tag}-workers"
  asg_arn     = "arn:aws:autoscaling:${var.aws_region}:${local.cuenta}:autoScalingGroup:*:autoScalingGroupName/${local.asg_nombre}"
  params_arn  = "arn:aws:ssm:${var.aws_region}:${local.cuenta}:parameter${local.param_prefijo}/*"
  roles       = local.crear_roles ? toset(["manager", "worker", "basico"]) : toset([])

  perfil = {
    for r in ["manager", "worker", "basico"] :
    r => local.crear_roles ? aws_iam_instance_profile.ec2[r].name : var.instance_profile_name
  }

  ecr_pull = [
    { Effect = "Allow", Action = ["ecr:GetAuthorizationToken"], Resource = "*" },
    {
      Effect   = "Allow"
      Action   = ["ecr:BatchCheckLayerAvailability", "ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer"]
      Resource = [for r in aws_ecr_repository.servicio : r.arn]
    },
  ]
}

resource "aws_iam_role" "ec2" {
  for_each = local.roles
  name     = "${local.nombre}-${each.key}"
  assume_role_policy = jsonencode({
    Version   = "2012-10-17"
    Statement = [{ Effect = "Allow", Principal = { Service = "ec2.amazonaws.com" }, Action = "sts:AssumeRole" }]
  })
}

# Session Manager (sin SSH) y Run Command.
resource "aws_iam_role_policy_attachment" "ssm" {
  for_each   = local.roles
  role       = aws_iam_role.ec2[each.key].name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

resource "aws_iam_role_policy" "manager" {
  count = local.crear_roles ? 1 : 0
  name  = "manager"
  role  = aws_iam_role.ec2["manager"].id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = concat(local.ecr_pull, [
      { Effect = "Allow", Action = ["ssm:PutParameter", "ssm:GetParameter"], Resource = local.params_arn },
      { Effect = "Allow", Action = ["secretsmanager:GetSecretValue"], Resource = aws_db_instance.principal.master_user_secret[0].secret_arn },
      { Effect = "Allow", Action = ["autoscaling:CompleteLifecycleAction"], Resource = local.asg_arn },
    ])
  })
}

resource "aws_iam_role_policy" "worker" {
  count = local.crear_roles ? 1 : 0
  name  = "worker"
  role  = aws_iam_role.ec2["worker"].id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = concat(local.ecr_pull, [
      { Effect = "Allow", Action = ["ssm:GetParameter"], Resource = local.params_arn },
      { Effect = "Allow", Action = ["autoscaling:CompleteLifecycleAction"], Resource = local.asg_arn },
    ])
  })
}

resource "aws_iam_instance_profile" "ec2" {
  for_each = local.roles
  name     = "${local.nombre}-${each.key}"
  role     = aws_iam_role.ec2[each.key].name
}
