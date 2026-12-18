-- Les règles RAPID_SUCCESSION et CUMULATIVE_AMOUNT passent par la topologie Kafka Streams
-- (BF-022) : l'historique par base de données n'est plus lu ni écrit, la table disparaît.
DROP TABLE customer_operations;
