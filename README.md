# BusinessFlow ERP Thailand

Production-oriented, multi-tenant ERP for Thai SMEs. The repository starts as a
modular monolith: accounting transactions remain strongly consistent while
bounded contexts can later be extracted through the transactional outbox.

## Repository

```text
backend/                 Spring Boot 4.1 / Java 21 API
frontend/                Angular 21 LTS / PrimeNG 21 web application
docs/                    Product, architecture, data, API, UX and delivery specs
infra/nginx/             Edge routing and security headers
.github/workflows/       CI quality gate
compose.yaml             PostgreSQL, Redis, MinIO, API and web
```

## Run locally

Prerequisites: Java 21, Maven 3.6.3+, Node 22.22.3+, Docker Compose.

```bash
cp .env.example .env
docker compose up --build
```

- Web: http://localhost:8088
- API health: http://localhost:8088/api/actuator/health
- MinIO console: http://localhost:9001

Local login:

```text
Email: owner@businessflow.local
Password: Admin@123
```

The `local` profile seeds this account for development only. Replace the JWT
secret and provision users through an approved identity/admin flow outside local.

For backend development:

```bash
docker compose up -d postgres redis minio
cd backend
SPRING_PROFILES_ACTIVE=local \
DB_URL=jdbc:postgresql://localhost:15432/businessflow \
REDIS_PORT=16379 mvn spring-boot:run
```

For frontend development:

```bash
cd frontend
npm install
npm start
```

## Delivery status

The architecture and product contracts for phases 1–11 are in
[docs/DELIVERY-PLAN.md](docs/DELIVERY-PLAN.md). This baseline is not represented
as legally compliant filing software. Tax outputs are preparation artifacts and
must be reviewed against current Revenue Department requirements before filing.
