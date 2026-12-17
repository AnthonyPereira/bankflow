# Rejeu d'une Dead Letter Topic (DLT)

## Quand l'utiliser

Un message arrive dans `<topic>.DLT` quand un consumer a échoué. Deux cas :
- une erreur de format : le message part en DLT tout de suite ;
- une erreur passagère (base injoignable, SMTP en panne) qui persiste après 10 nouvelles tentatives (environ 5 minutes).

La DLT garde le message intact, avec la même clé et la même partition. Des en-têtes de diagnostic sont ajoutés : `kafka_dlt-exception-fqcn`, `kafka_dlt-exception-message`, `kafka_dlt-original-topic`, `kafka_dlt-original-partition` et `kafka_dlt-original-offset`.

| DLT | Consumer | Groupe |
|---|---|---|
| `bank.users.DLT` | Customer Service | `customer-service` |
| `bank.customers.DLT` | Banking Service | `banking-service` |
| `bank.customers.DLT` | Notification Service | `notification-service` |
| `bank.transactions.DLT` | Notification Service | `notification-service` |
| `bank.transfers.DLT` | Notification Service | `notification-service` |

## 1. Diagnostiquer

1. Ouvrir Kafka UI (http://localhost:8090 en local), choisir le topic `<topic>.DLT`, puis l'onglet Messages, et lire les en-têtes.
2. Lire les logs du service :

   ```bash
   docker compose logs <service> | grep "envoyé en DLT"
   ```

   Les logs donnent le topic, la partition, l'offset et le type d'exception. Ils ne contiennent jamais le contenu du message.

3. Distinguer les deux cas :
   - erreur de format (`InvalidEventException`, `JacksonException`…) : le message est invalide. Ne pas le rejouer tel quel ;
   - erreur passagère (`DataAccessException`, `MailException`…) : corriger la cause (base, SMTP), puis rejouer.

## 2. Rejouer

Le principe : republier la valeur et la clé du message sur le topic d'origine. C'est sans risque, car les consumers dédupliquent sur `eventId` (table `processed_events`).

Commandes en local, avec les outils du conteneur Kafka (`bankflow-kafka`) :

```bash
# Lire les messages de la DLT avec leur clé (séparateur « | »)
docker exec bankflow-kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 --topic bank.transactions.DLT \
  --from-beginning --timeout-ms 10000 \
  --property print.key=true --property key.separator="|" > dlt.txt

# Republier sur le topic d'origine (même clé, donc même partition)
docker exec -i bankflow-kafka /opt/kafka/bin/kafka-console-producer.sh \
  --bootstrap-server localhost:9092 --topic bank.transactions \
  --property parse.key=true --property key.separator="|" < dlt.txt
```

- Si la commande ne se connecte pas, vérifier le port interne du broker dans `docker-compose.yml`.
- Pour ne rejouer qu'une partie des messages, éditer `dlt.txt` avant de republier.
- `dlt.txt` peut contenir des données personnelles (adresses email). Le supprimer après le rejeu et ne jamais le commiter.

## 3. Vérifier

- Le message apparaît comme consommé : dans Kafka UI, le lag du groupe est à 0.
- L'effet métier est présent, par exemple une ligne dans `notifications`.
- Une seule ligne existe dans `processed_events` pour cet `eventId`.

## 4. Après le rejeu

La DLT n'est pas vidée par le rejeu. Elle expire selon sa rétention (voir [topics.md](../kafka/topics.md)).

Noter dans un ticket l'`eventId`, la cause et la date du rejeu.

## Événement d'outbox en échec définitif

Côté producteur, le statut `FAILED` est réservé aux erreurs permanentes : payload illisible (exception Jackson), `RecordTooLargeException` ou `SerializationException` au moment de l'envoi. Une panne Kafka ne passe plus en `FAILED` : l'événement reste `PENDING` et est retenté sans fin. Un `FAILED` bloque les événements suivants de la même clé, pour garder l'ordre. Si l'erreur est vraiment permanente, le signaler comme un bug ; sinon (ligne bloquée par l'ancien comportement), le remettre en attente dans la base du service :

```sql
SELECT id, event_type, message_key, attempts, last_error FROM outbox_events WHERE status = 'FAILED';
UPDATE outbox_events SET status = 'PENDING', attempts = 0, next_attempt_at = now() WHERE id = '<id>';
```

Un événement `FAILED` avec `last_error` d'une exception Jackson a un contenu illisible : ne pas le remettre en attente, mais le signaler comme un bug.
