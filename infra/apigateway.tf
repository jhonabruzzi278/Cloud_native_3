# HTTP API -> (JWT authorizer) -> VPC Link -> ALB interno -> BFF.

locals {
  # Ruta -> scope que exige (igual que openapi-bff.yaml). Los scopes van SIN prefijo api://, como vienen en scp.
  rutas = {
    "GET /bff/catalogo"             = "ventas.leer"
    "POST /bff/checkout"            = "ventas.crear"
    "GET /bff/ordenes/{ordenId}"    = "ventas.leer"
    "GET /bff/mis-ventas"           = "ventas.leer"
    "GET /bff/mis-ventas/{eventId}" = "ventas.leer"
    "GET /bff/panel/ventas"         = "ventas.leer"
  }
}

resource "aws_apigatewayv2_api" "ventas" {
  name          = "${local.nombre}-api"
  protocol_type = "HTTP"

  cors_configuration {
    allow_origins  = concat([local.frontend_url], var.cors_extra_origins)
    allow_methods  = ["GET", "POST", "OPTIONS"]
    allow_headers  = ["authorization", "content-type", "idempotency-key", "x-correlation-id"]
    expose_headers = ["location", "retry-after", "x-correlation-id"]
    max_age        = 300
  }
}

resource "aws_apigatewayv2_authorizer" "entra" {
  api_id           = aws_apigatewayv2_api.ventas.id
  name             = "entra-id"
  authorizer_type  = "JWT"
  identity_sources = ["$request.header.Authorization"]

  jwt_configuration {
    issuer   = "https://login.microsoftonline.com/${var.entra_tenant_id}/v2.0"
    audience = [var.entra_api_client_id]
  }
}

resource "aws_apigatewayv2_vpc_link" "interno" {
  name               = "${local.nombre}-vpclink"
  subnet_ids         = aws_subnet.app[*].id
  security_group_ids = [aws_security_group.este["vpc_link"].id]
}

resource "aws_apigatewayv2_integration" "bff" {
  api_id             = aws_apigatewayv2_api.ventas.id
  integration_type   = "HTTP_PROXY"
  integration_method = "ANY"
  integration_uri    = aws_lb_listener.interno.arn
  connection_type    = "VPC_LINK"
  connection_id      = aws_apigatewayv2_vpc_link.interno.id
}

resource "aws_apigatewayv2_route" "bff" {
  for_each             = local.rutas
  api_id               = aws_apigatewayv2_api.ventas.id
  route_key            = each.key
  target               = "integrations/${aws_apigatewayv2_integration.bff.id}"
  authorization_type   = "JWT"
  authorizer_id        = aws_apigatewayv2_authorizer.entra.id
  authorization_scopes = [each.value]
}

resource "aws_cloudwatch_log_group" "api" {
  name              = "/apigateway/${local.nombre}"
  retention_in_days = 7
}

resource "aws_apigatewayv2_stage" "defecto" {
  api_id      = aws_apigatewayv2_api.ventas.id
  name        = "$default"
  auto_deploy = true

  default_route_settings {
    throttling_rate_limit  = 20
    throttling_burst_limit = 40
  }

  access_log_settings {
    destination_arn = aws_cloudwatch_log_group.api.arn
    format = jsonencode({
      id     = "$context.requestId", ip = "$context.identity.sourceIp", ruta = "$context.routeKey",
      estado = "$context.status", authError = "$context.authorizer.error", latenciaMs = "$context.responseLatency"
    })
  }

  depends_on = [aws_apigatewayv2_route.bff]
}
