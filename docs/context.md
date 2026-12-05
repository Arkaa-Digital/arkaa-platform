# Context - arkaa-platform

Phase 0 starts with a Java 25 and Spring Boot 4 Maven reactor. It contains the
Arkaa BOM, shared kernel, platform starter, service placeholders and a runnable
compact application. Run `./mvnw verify` from the repository root with a Java 25
JDK to exercise formatting, style, architecture and domain coverage gates.

Pull requests build and test the reactor, publish the test results and scan the
Maven SBOM with Trivy. The scheduled OWASP check runs when the repository has an
`NVD_API_KEY` secret.

The shared kernel provides immutable tenant and facility contexts, UUID v7,
typed clinical references, exact decimal money and quantity, and RFC 9457 problem
details with stable codes. Its Maven build enforces 90% line coverage.

Next: CORE-003 adds persistence auditing and tenant row-level security.
