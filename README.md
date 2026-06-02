# event-ledger

# Event Ledger System

A distributed event processing system for financial transactions, consisting of two microservices: Event Gateway and Account Service.

## Architecture Overview

Browser / Client ──────→ │ Event Gateway API │ Port 8080 │ (public-facing) │ └──────┬───────────────┘ │ REST (sync) ▼ ┌──────────────────────┐ │ Account Service │ Port 8081 │ (internal) │ └──────────────────────┘



### Event Gateway (Port 8080)
- Public-facing API for event submission and retrieval
- Stores event records in H2 in-memory database
- Implements circuit breaker, retry, and timeout for resilience
- Propagates distributed traces to downstream services

### Account Service (Port 8081)
- Internal service for account balance management
- Maintains transaction history per account
- Handles idempotency at the transaction level
- Calculates balances correctly regardless of event arrival order

## Key Features

- **Idempotency**: Duplicate event submissions return the original event without reprocessing
- **Out-of-order tolerance**: Events are stored and ordered by `eventTimestamp`, not arrival time
- **Distributed tracing**: Trace IDs flow from Gateway to Account Service via HTTP headers
- **Structured logging**: JSON-formatted logs with trace context
- **Circuit breaker**: Prevents cascade failures when Account Service is unavailable
- **Graceful degradation**: Event queries work even when Account Service is down

## Prerequisites

- Java 17+
- Maven 3.8+
- Docker & Docker Compose (for containerized deployment)

## Setup Instructions

### Option 1: Docker Compose (Recommended)

```bash
# Build and start both services
docker-compose up --build

# Services will be available at:
# - Event Gateway: [localhost](http://localhost:8080)
# - Account Service: [localhost](http://localhost:8081)
