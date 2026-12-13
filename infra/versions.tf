terraform {
  required_version = ">= 1.7.0" # las pruebas usan mock_provider

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = ">= 5.40, < 7.0"
    }
  }
}

provider "aws" {
  region  = var.aws_region
  profile = var.aws_profile

  default_tags {
    tags = {
      Project   = var.project_tag
      ManagedBy = "Terraform"
    }
  }
}
