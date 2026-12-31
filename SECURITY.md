# Security Policy

## Reporting a vulnerability

Please do **not** open a public GitHub issue for security vulnerabilities.

Instead, report security issues privately using GitHub **Private Vulnerability Reporting** (under the repository's **Security** tab), or contact the repository maintainers directly. Include:

- Affected endpoint, file path, or workflow
- Steps to reproduce or a minimal proof of concept
- Potential impact (data exposure, auth bypass, financial integrity, etc.)

We aim to acknowledge reports promptly and coordinate a fix before public disclosure.

## Architecture & security controls

See [docs/SECURITY.md](docs/SECURITY.md) for authentication, session lifecycle, CSRF protection, rate limiting, authorization boundaries, CSV export formula-injection neutralization, and operational logging controls.
