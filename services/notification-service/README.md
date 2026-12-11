# Notification Service

Microservice BankFlow, projet Spring Boot **indépendant** (aucun code partagé avec les autres services).

| | |
|---|---|
| Port | `8084` |
| Base de données | `notification_db` |
| Package racine | `com.bankflow.notification` |

## Commandes

```bash
./mvnw verify                      # build + tests (Docker requis pour Testcontainers)
./mvnw spring-boot:test-run        # démarrage local avec PostgreSQL/Kafka en conteneurs
```

## API des notifications (client connecté)

Toutes les routes exigent le rôle `ROLE_CLIENT` (un administrateur reçoit 403, il n'a pas de fiche client). Le client est retrouvé par le `sub` du JWT, relié au `customerId` grâce au `userId` des événements `CustomerCreated` et `CustomerUpdated`. Tant que son contact n'est pas arrivé, la liste est vide et le compteur vaut 0.

| Route | Réponse |
|---|---|
| `GET /notifications?page=0&size=20` | Page de notifications, la plus récente d'abord (`size` de 1 à 50) |
| `GET /notifications/unread-count` | `{"unread": n}` |
| `PATCH /notifications/{id}/read` | 204, idempotent ; 404 si la notification n'est pas la sienne |
| `POST /notifications/read-all` | 204 |
| `GET /notifications/stream` | Flux SSE (`text/event-stream`) |

## Flux SSE

- `event: ready` (data `{}`) dès l'ouverture, puis `event: notification` (`id:` = identifiant de la notification, data = notification en JSON) à chaque nouvelle notification du client.
- Un commentaire `: ping` est envoyé toutes les 25 s (`bankflow.notifications.stream.heartbeat`), sous le read-timeout de 30 s de la Gateway.
- Le flux se ferme à l'expiration du jeton ou après 30 min au plus (`bankflow.notifications.stream.max-duration`) : le client se reconnecte avec un jeton neuf.
- Plusieurs flux par utilisateur sont permis, mais le total est plafonné (`bankflow.notifications.stream.max-connections`, 500) : au-delà, 503 `Trop de flux de notifications ouverts.`
- La réponse porte `X-Accel-Buffering: no` et `Cache-Control: no-cache` pour qu'aucun proxy ne bufferise le flux.

Spécifications : voir le cahier des charges et le [backlog](../../BACKLOG.md).
