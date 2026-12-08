# `./start-all-services.sh` Command Reference

Before running the script for the first time, make sure it has execute permissions:

```bash
chmod +x start-all-services.sh
```

---

## Starting Services

| Command | What it does |
| :--- | :--- |
| `./start-all-services.sh` | Checks PostgreSQL, RabbitMQ, and Keycloak, compiles the project, and starts all 9 services in strict dependency order. |
| `./start-all-services.sh all` | Same as running the script with no arguments (starts all 9 services). |
| `./start-all-services.sh start` | Same as above (starts all 9 services). |
| `./start-all-services.sh run` | Same as above (starts all 9 services). |
| `./start-all-services.sh core` | Checks infrastructure, compiles, and starts only the 3 core services: Config Server, Discovery Service, and API Gateway. |
| `./start-all-services.sh base` | Same as `core` (starts only the 3 core services). |
| `./start-all-services.sh <svc1> <svc2>` | Starts only the specific services you list. Prompts to start core services first if they are not already running. |
| `./start-all-services.sh start <svc1> <svc2>` | Explicit syntax to start specific services (e.g., `./start-all-services.sh start payment account`). |
| `./start-all-services.sh core <svc1>` | Starts the 3 core services plus any extra domain services you list after `core`. |

---

## Stopping Services

| Command | What it does |
| :--- | :--- |
| `./start-all-services.sh stop` | Gracefully stops all running services in reverse dependency order (force-kills after 10 seconds if needed). |
| `./start-all-services.sh stop all` | Same as `stop` (stops all running services). |
| `./start-all-services.sh stop core` | Stops only the 3 core services (API Gateway, Discovery Service, and Config Server). |
| `./start-all-services.sh stop base` | Same as `stop core`. |
| `./start-all-services.sh stop <svc1> <svc2>` | Stops only the specific services you list (e.g., `./start-all-services.sh stop payment notification`). |

---

## Restarting Services

| Command | What it does |
| :--- | :--- |
| `./start-all-services.sh restart` | Stops all 9 services, waits 2 seconds, and starts them all back up. |
| `./start-all-services.sh restart all` | Same as `restart`. |
| `./start-all-services.sh restart core` | Stops and restarts only the 3 core services. |
| `./start-all-services.sh restart base` | Same as `restart core`. |
| `./start-all-services.sh restart <svc1> <svc2>` | Stops and restarts only the specific services you list (e.g., `./start-all-services.sh restart listing rental`). |

---

## Checking Status and Logs

| Command | What it does |
| :--- | :--- |
| `./start-all-services.sh status` | Prints a formatted table showing the health status (`UP`, `STARTING`, or `DOWN`), port, PID, and log path for all 9 services. |
| `./start-all-services.sh logs` | Lists all existing log files inside the `.logs/` directory. |
| `./start-all-services.sh logs <svc>` | Live-streams (`tail -f`) the log output for one specific service (press `Ctrl+C` to exit). |

---

## Accepted Service Names (`<svc>`)

You can use either the full module name or any accepted shortcut when targeting specific services:

* **Config Server (Port 8888):** `config`, `config-server`
* **Discovery Service (Port 8761):** `discovery`, `eureka`, `discovery-service`
* **API Gateway (Port 8080):** `gateway`, `api-gateway`, `gateway-service`
* **Account Service (Port 8081):** `account`, `account-service`
* **Listing Service (Port 8082):** `listing`, `listing-service`
* **Rental Service (Port 8083):** `rental`, `rental-service`
* **Payment Service (Port 8084):** `payment`, `payment-service`
* **Search Service (Port 8085):** `search`, `search-service`
* **Notification Service (Port 8086):** `notification`, `notification-service`