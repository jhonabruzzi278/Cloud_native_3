# ALB público (frontend) en subredes públicas y ALB interno (BFF) en subredes privadas. DNS nativo del ALB.

resource "aws_lb" "publico" {
  name               = "${local.nombre}-publico"
  load_balancer_type = "application"
  internal           = false
  subnets            = aws_subnet.publica[*].id
  security_groups    = [aws_security_group.este["alb_publico"].id]
}

resource "aws_lb_target_group" "front" {
  name                 = "${local.nombre}-front"
  port                 = 8080
  protocol             = "HTTP"
  vpc_id               = aws_vpc.principal.id
  deregistration_delay = 30

  health_check {
    path                = "/health"
    matcher             = "200"
    interval            = 15
    healthy_threshold   = 2
    unhealthy_threshold = 3
  }
}

resource "aws_lb_listener" "publico" {
  load_balancer_arn = aws_lb.publico.arn
  port              = 80
  protocol          = "HTTP"

  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.front.arn
  }
}

resource "aws_lb" "interno" {
  name               = "${local.nombre}-interno"
  load_balancer_type = "application"
  internal           = true
  subnets            = aws_subnet.app[*].id
  security_groups    = [aws_security_group.este["alb_interno"].id]
}

resource "aws_lb_target_group" "bff" {
  name                 = "${local.nombre}-bff"
  port                 = 8081
  protocol             = "HTTP"
  vpc_id               = aws_vpc.principal.id
  deregistration_delay = 30

  # Única ruta del puerto de la API que responde 200 sin token (metadatos RFC 9728).
  health_check {
    path                = "/.well-known/oauth-protected-resource"
    matcher             = "200"
    interval            = 15
    healthy_threshold   = 2
    unhealthy_threshold = 3
  }
}

resource "aws_lb_listener" "interno" {
  load_balancer_arn = aws_lb.interno.arn
  port              = 80
  protocol          = "HTTP"

  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.bff.arn
  }
}
