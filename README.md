# PayWallet — Peer-to-Peer Payments Backend

A digital wallet service: user registration, wallet top-up and money transfers, exposed as REST APIs.

**Stack:** Java 17, Spring Boot 3.3, Spring Security (JWT), Spring Data JPA, MySQL, JUnit 5, Swagger/OpenAPI, Docker

## Highlights

- **ACID-safe transfers** – debit, credit and ledger entry commit (or roll back) together in one DB transaction.
- **No overdraft under concurrency** – both wallets are locked with `SELECT ... FOR UPDATE`, always in ascending id order, so parallel requests can't double-spend and opposite transfers can't deadlock.
- **Idempotency keys** – every transfer requires an `Idempotency-Key` header. A retry returns the original result and never pays twice. A unique `(sender, key)` DB constraint backs this up if two identical requests race. Reusing a key for a *different* payment returns `409`.
- **JWT authentication** – stateless, BCrypt-hashed passwords.
- **Tests** – JUnit integration tests (HTTP layer + DB) and concurrency tests (same-key race, overdraft race, opposing transfers).
- **Swagger UI** at `/swagger-ui.html`, **Docker** + `docker-compose`.

## Screenshot

![PayWallet Swagger UI](docs/swagger.png)

## Run with Docker (easiest)

```bash
docker compose up --build
```

API on http://localhost:8080 · Swagger UI on http://localhost:8080/swagger-ui.html

If port 8080 is already in use, change `"8080:8080"` to `"8081:8080"` in `docker-compose.yml` and use port 8081 instead.

## Run locally

Requires JDK 17+, Maven and a MySQL server.

```bash
export DB_URL="jdbc:mysql://localhost:3306/paywallet?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true"
export DB_USERNAME=root
export DB_PASSWORD=root
export JWT_SECRET="replace-with-a-random-string-of-32+-characters"
mvn spring-boot:run
```

## Run the tests

Tests use an in-memory H2 database, so no MySQL is needed:

```bash
mvn test
```

## API

| Method | Endpoint | Auth | Description |
|--------|----------|------|-------------|
| POST | `/api/auth/register` | – | Create user + empty wallet |
| POST | `/api/auth/login` | – | Returns a JWT |
| GET | `/api/wallet` | JWT | Your wallet and balance |
| POST | `/api/wallet/top-up` | JWT | Add money `{ "amount": 100.00 }` |
| POST | `/api/transfers` | JWT | Send money (needs `Idempotency-Key` header) |
| GET | `/api/transactions?page=0&size=20` | JWT | History, newest first |

Errors: `400` validation · `401` bad/missing token · `404` unknown recipient · `409` duplicate email / key reused with a different request · `422` insufficient balance.

## Example

```bash
# register two users
curl -X POST localhost:8080/api/auth/register -H 'Content-Type: application/json' \
  -d '{"name":"Alice","email":"alice@example.com","password":"password123"}'
curl -X POST localhost:8080/api/auth/register -H 'Content-Type: application/json' \
  -d '{"name":"Bob","email":"bob@example.com","password":"password123"}'

# log in as Alice
TOKEN=$(curl -s -X POST localhost:8080/api/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"alice@example.com","password":"password123"}' | python3 -c 'import sys,json;print(json.load(sys.stdin)["token"])')

# top up, then send 25.00 to Bob (run the transfer twice: money moves only once)
curl -X POST localhost:8080/api/wallet/top-up -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"amount":100.00}'

curl -X POST localhost:8080/api/transfers -H "Authorization: Bearer $TOKEN" \
  -H 'Idempotency-Key: 7c0e1f6e-1111-4a2b-9d3c-000000000001' \
  -H 'Content-Type: application/json' -d '{"toEmail":"bob@example.com","amount":25.00}'
```

## Project structure

```
src/main/java/com/paywallet
├── config/       SecurityConfig, OpenApiConfig
├── controller/   Auth, Wallet, Transfer REST controllers
├── dto/          Request/response records
├── exception/    Domain exceptions + global handler
├── model/        User, Wallet, WalletTransaction (ledger)
├── repository/   Spring Data JPA repositories
├── security/     JwtService, JwtAuthFilter
└── service/      AuthService, WalletService, TransferService (core money logic)
```
