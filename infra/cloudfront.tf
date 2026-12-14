# HTTPS para la SPA sin comprar dominio (D4). Sin caché: es una demostración y config.js cambia por despliegue.

data "aws_cloudfront_cache_policy" "sin_cache" {
  count = var.enable_cloudfront ? 1 : 0
  name  = "Managed-CachingDisabled"
}

resource "aws_cloudfront_distribution" "front" {
  count       = var.enable_cloudfront ? 1 : 0
  enabled     = true
  comment     = "${local.nombre} frontend"
  price_class = "PriceClass_100"

  origin {
    domain_name = aws_lb.publico.dns_name
    origin_id   = "alb"
    custom_origin_config {
      http_port              = 80
      https_port             = 443
      origin_protocol_policy = "http-only"
      origin_ssl_protocols   = ["TLSv1.2"]
    }
  }

  default_cache_behavior {
    target_origin_id       = "alb"
    viewer_protocol_policy = "redirect-to-https"
    allowed_methods        = ["GET", "HEAD"]
    cached_methods         = ["GET", "HEAD"]
    cache_policy_id        = data.aws_cloudfront_cache_policy.sin_cache[0].id
  }

  restrictions {
    geo_restriction {
      restriction_type = "none"
    }
  }

  viewer_certificate {
    cloudfront_default_certificate = true
  }
}

locals {
  frontend_url = var.enable_cloudfront ? "https://${aws_cloudfront_distribution.front[0].domain_name}" : "http://${aws_lb.publico.dns_name}"
}
