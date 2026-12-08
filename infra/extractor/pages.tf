# ops 루틴이 정가를 못 읽은 건의 실제 페이지를 보고 몰별 규칙 초안을 쓰게 하는 보관소(TeamPiKi/extractor#174).
resource "aws_s3_bucket" "pages" {
  bucket = "piki-extraction-pages-${data.aws_caller_identity.current.account_id}"
}

resource "aws_s3_bucket_public_access_block" "pages" {
  bucket                  = aws_s3_bucket.pages.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_lifecycle_configuration" "pages" {
  bucket = aws_s3_bucket.pages.id

  rule {
    id     = "expire-pages"
    status = "Enabled"

    filter {
      prefix = "pages/"
    }

    expiration {
      days = 365
    }
  }
}

resource "aws_iam_role_policy" "extractor_pages" {
  name = "${var.name_prefix}-pages"
  role = aws_iam_role.extractor.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["s3:PutObject"]
      Resource = "${aws_s3_bucket.pages.arn}/pages/*"
    }]
  })
}

# 접근 키는 terraform 밖에서 발급한다. 비밀 값을 state 에 남기지 않는다.
resource "aws_iam_user" "pages_reader" {
  name = "${var.name_prefix}-pages-reader"
}

resource "aws_iam_user_policy" "pages_reader" {
  name = "${var.name_prefix}-pages-read"
  user = aws_iam_user.pages_reader.name
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = ["s3:GetObject"]
        Resource = "${aws_s3_bucket.pages.arn}/pages/*"
      },
      {
        Effect    = "Allow"
        Action    = ["s3:ListBucket"]
        Resource  = aws_s3_bucket.pages.arn
        Condition = { StringLike = { "s3:prefix" = ["pages/*"] } }
      },
    ]
  })
}

output "pages_bucket" { value = aws_s3_bucket.pages.bucket }
