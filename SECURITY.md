# Security Policy

## Supported versions

KKCoca Transfer currently has no formally supported release.

| Version | Supported |
| --- | --- |
| `1.0.2` | Current version; formal public security support not yet declared |
| `1.0.1` | Superseded by `1.0.2`; was the internal frozen artifact for the internal host product |
| `1.0.0` | Superseded by `1.0.1`; missing blank relation-value fix |
| `0.1.0-SNAPSHOT` | No; superseded development snapshot |

Security support begins only after a non-snapshot version is published with an explicit support policy.

## Reporting a vulnerability

Do not report vulnerabilities, credentials, production data, or exploit details in a public issue.

Before the first formal release, the public repository must enable a private vulnerability-reporting channel, preferably GitHub private vulnerability reporting. Once enabled, use the repository's **Security → Report a vulnerability** entry. Until that channel is available, the project must remain marked as a development snapshot and must not claim formal security support.

When reporting, include the affected version or commit, impact, reproduction conditions, and any proposed mitigation. Remove credentials and personally identifiable or customer information from all evidence.

The maintainers will acknowledge reports, assess severity, coordinate a fix and disclosure window, and publish a security advisory when a supported release exists. Response-time commitments will be added with the first formal support policy.
