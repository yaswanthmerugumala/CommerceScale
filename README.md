# CommerceScale

A Java-based backend for a scalable e-commerce platform, built with Spring Boot, PostgreSQL, Apache Kafka, and Docker.

CommerceScale demonstrates core e-commerce workflows alongside backend engineering patterns such as JWT-based authentication, inventory reservations, transactional outbox processing, asynchronous notifications, retry handling, and idempotent delivery.

## Technology Stack

| Technology | Purpose |
|---|---|
| Java 21 | Application development |
| Spring Boot 4.1.2 | Backend framework |
| Spring MVC | REST APIs |
| Spring Security | Application security |
| OAuth2 Resource Server | JWT authentication |
| Spring Data JPA / Hibernate | Database persistence |
| PostgreSQL 17 | Relational database |
| Flyway | Database schema migrations |
| Apache Kafka 4.0.0 | Event messaging |
| Docker Compose | Local infrastructure |
| JUnit / Spring Boot Test | Automated testing |
| Testcontainers | Database integration testing |
| Maven | Build and dependency management |

## Architecture

CommerceScale uses a modular application structure, with business capabilities organized into separate Java packages.

```text
CommerceScale
│
├── cart
├── catalog
├── common
├── config
├── identity
├── inventory
├── notification
├── order
├── outbox
└── payment
```

### Core modules

| Module | Responsibility |
|---|---|
| Identity | User registration, authentication, and token management |
| Catalog | Product creation, retrieval, updates, and deletion |
| Cart | Shopping cart and cart item management |
| Inventory | Stock management and inventory reservations |
| Order | Checkout and order management |
| Payment | Payment processing through a simulated provider |
| Outbox | Persistence and publishing of application events |
| Notification | Notification inbox, processing, retry handling, and delivery persistence |
| Common | Shared application functionality |
| Config | Security, JWT, password, and Kafka configuration |

### Event-driven processing

CommerceScale implements an event-driven processing flow using a transactional outbox and notification inbox.

```text
Business Operation
       |
       v
Database Transaction
       |
       v
Transactional Outbox
       |
       v
Outbox Publisher
       |
       v
Apache Kafka
       |
       v
Notification Inbox
       |
       v
Notification Processor
       |
       v
Email Provider
       |
       v
Notification Deliveries
```

The notification delivery implementation includes:

- Database-backed notification delivery records.
- Event ID-based idempotency.
- Notification claiming and leasing.
- Retry handling for failed notifications.
- Failed notification administration.
- Retry audit persistence.

The current email provider simulates email delivery and persists delivery records in PostgreSQL. It does not send real emails through an external email service.

## Implemented Features

### Authentication and security
- User registration and login.
- JWT-based authentication.
- Refresh token management.
- Logout and logout-all operations.
- Role-based security configuration.

### Product catalog
- Create products.
- Retrieve individual products.
- List products.
- Update products.
- Delete products.

### Shopping cart
- Retrieve shopping cart.
- Add products to cart.
- Update cart items.
- Remove individual items.
- Clear cart.

### Inventory management
- Inventory management.
- Stock reservations.
- Reservation release.
- Reservation fulfillment.
- Reservation expiration configuration.

### Order management
- Checkout workflow.
- Order retrieval.
- Order listing.

### Payments
- Payment processing through a simulated payment provider.
- Configurable payment failure simulation.

### Asynchronous notifications
- Transactional outbox infrastructure.
- Kafka-based event publishing and consumption.
- Notification inbox persistence.
- Scheduled notification processing.
- Retry and failure handling.
- Idempotent notification delivery.

## REST API Overview

Base URL:

```text
http://localhost:8080
```

| HTTP Method | Endpoint | Description |
|---|---|---|
| POST | `/api/v1/auth/register` | Register a user |
| POST | `/api/v1/auth/login` | Authenticate a user |
| POST | `/api/v1/auth/refresh` | Refresh authentication tokens |
| POST | `/api/v1/auth/logout` | Logout |
| POST | `/api/v1/auth/logout-all` | Logout from all sessions |
| POST | `/api/v1/products` | Create a product |
| GET | `/api/v1/products` | List products |
| GET | `/api/v1/products/{id}` | Retrieve a product |
| PUT | `/api/v1/products/{id}` | Update a product |
| DELETE | `/api/v1/products/{id}` | Delete a product |
| GET | `/api/v1/cart` | Retrieve shopping cart |
| POST | `/api/v1/cart/items` | Add cart item |
| PUT | `/api/v1/cart/items/{productId}` | Update cart item |
| DELETE | `/api/v1/cart/items/{productId}` | Remove cart item |
| DELETE | `/api/v1/cart` | Clear cart |
| POST | `/api/v1/inventory/products/{productId}` | Manage product inventory |
| GET | `/api/v1/inventory/products/{productId}` | Retrieve product inventory |
| POST | `/api/v1/inventory/products/{productId}/reservations` | Reserve inventory |
| POST | `/api/v1/inventory/reservations/{reservationId}/release` | Release reservation |
| POST | `/api/v1/inventory/reservations/{reservationId}/fulfill` | Fulfill reservation |
| POST | `/api/v1/orders/checkout` | Checkout |
| GET | `/api/v1/orders` | List orders |
| GET | `/api/v1/orders/{orderId}` | Retrieve order |
| POST | `/api/v1/payments` | Process payment |
| GET | `/api/v1/admin/notifications/failed` | List failed notifications |
| POST | `/api/v1/admin/notifications/{eventId}/retry` | Retry failed notification |

Authentication and authorization requirements depend on the configured security rules.

## Database Design

PostgreSQL is the primary application database.

Flyway manages database schema changes through versioned SQL migrations.

| Migration | Description |
|---|---|
| V1–V9 | Core identity, catalog, inventory, reservations, cart, orders, and payments |
| V10 | Transactional outbox |
| V11 | Outbox event leasing |
| V12 | Notification inbox |
| V13 | Notification retries and leasing |
| V14 | User roles |
| V15 | Notification retry audit |
| V16 | Notification delivery records |

Hibernate uses schema validation rather than automatically creating or modifying database tables.

```properties
spring.jpa.hibernate.ddl-auto=validate
```

## Prerequisites

Install the following:

- JDK 21
- Docker Desktop
- Git
- PowerShell
- IntelliJ IDEA Community Edition (recommended)

The project includes a Maven wrapper, so a separate Maven installation is not required.

## Local Setup — Windows

### 1. Clone the repository

```powershell
git clone https://github.com/yaswanthmerugumala/CommerceScale.git
cd commercescale
```

### 2. Configure Docker environment variables

Create a `.env` file in the project root:

```text
DB_NAME=commercescale
DB_USERNAME=<your_database_username>
DB_PASSWORD=<your_database_password>
```

Keep `.env` out of version control.

### 3. Start PostgreSQL and Kafka

```powershell
docker compose up -d
```

Verify container status:

```powershell
docker compose ps
```

PostgreSQL is exposed on port `5432`.

Kafka is exposed on port `9092`.

### 4. Configure application environment variables

Docker Compose reads `.env` automatically, but a Spring Boot application launched directly from PowerShell does not.

Set the following variables in the PowerShell session used to launch the application:

```powershell
$env:DB_URL = "jdbc:postgresql://localhost:5432/commercescale"
$env:DB_USERNAME = "<your_database_username>"
$env:DB_PASSWORD = "<your_database_password>"
$env:KAFKA_BOOTSTRAP_SERVERS = "localhost:9092"
```

Generate a JWT secret for the current session:

```powershell
$bytes = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
$env:JWT_SECRET = [Convert]::ToBase64String($bytes)
$rng.Dispose()
$bytes = $null
```

Do not commit secrets or share them in source control.

### 5. Run database migrations

Flyway runs automatically when the Spring Boot application starts.

### 6. Start the application

```powershell
.\mvnw.cmd spring-boot:run
```

The application should be available at:

```text
http://localhost:8080
```

Health endpoint:

```text
http://localhost:8080/actuator/health
```

## Enabling Asynchronous Processing

The outbox publisher and notification processor are disabled by default.

Enable them in the PowerShell session before starting the application:

```powershell
$env:APP_OUTBOX_PUBLISHER_ENABLED = "true"
$env:APP_NOTIFICATION_PROCESSOR_ENABLED = "true"
```

Both components use a default processing interval of 5 seconds.

Restart the application after changing these environment variables.

## Running Tests

Run the full test suite:

```powershell
.\mvnw.cmd clean test
```

Integration tests use Testcontainers and require Docker Desktop to be running.

## Configuration Reference

| Environment variable | Purpose |
|---|---|
| `DB_URL` | PostgreSQL JDBC connection URL |
| `DB_USERNAME` | Database username |
| `DB_PASSWORD` | Database password |
| `JWT_SECRET` | JWT signing secret |
| `KAFKA_BOOTSTRAP_SERVERS` | Kafka bootstrap address |
| `APP_OUTBOX_PUBLISHER_ENABLED` | Enables outbox publishing |
| `APP_NOTIFICATION_PROCESSOR_ENABLED` | Enables notification processing |

## Current Limitations

- Payments use a simulated provider rather than a real payment gateway.
- Email delivery is simulated and persisted in PostgreSQL.
- PostgreSQL and Kafka are provisioned through Docker Compose; the application runs separately.
- The application is currently structured as a modular Spring Boot application rather than independently deployed microservices.

## Project Goals

CommerceScale is an ongoing backend engineering project focused on demonstrating:

- Clean separation of business capabilities.
- Secure REST API development.
- Relational database design and schema migrations.
- Transactional event publishing.
- Asynchronous event processing.
- Resilient notification workflows.
- Idempotency and retry handling.
- Integration testing with real infrastructure through Testcontainers.
