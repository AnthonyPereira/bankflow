#!/bin/bash
# Crée les topics BankFlow de façon déclarative (BF-003-03).
# Le script est idempotent : il peut être relancé à chaque démarrage.
# La configuration de chaque topic est expliquée dans docs/kafka/topics.md.
set -euo pipefail

BOOTSTRAP_SERVER="${BOOTSTRAP_SERVER:-kafka:29092}"
KAFKA_BIN=/opt/kafka/bin
DAY_MS=86400000

# Usage : create_topic <nom> <partitions> <rétention en jours>
create_topic() {
    "$KAFKA_BIN/kafka-topics.sh" --bootstrap-server "$BOOTSTRAP_SERVER" --create --if-not-exists \
        --topic "$1" \
        --partitions "$2" \
        --replication-factor 1 \
        --config cleanup.policy=delete \
        --config min.insync.replicas=1 \
        --config retention.ms=$(($3 * DAY_MS))
}

create_topic bank.users 3 30
create_topic bank.customers 3 30
create_topic bank.accounts 6 30
create_topic bank.transfers 6 30
create_topic bank.transfer-reviews 6 30
create_topic bank.transfer-decisions 6 30
create_topic bank.transfer-outcomes 6 30
create_topic bank.transactions 6 30
create_topic bank.fraud-alerts 3 90
create_topic bank.onboarding-commands 6 30
create_topic bank.onboarding-replies 6 30
create_topic bank.onboarding-failures 6 30

# Dead Letter Topics (BF-013) : même nombre de partitions que le topic d'origine, car le message
# en échec est republié dans la partition de même numéro
create_topic bank.users.DLT 3 30
create_topic bank.customers.DLT 3 30
create_topic bank.accounts.DLT 6 30
create_topic bank.transfers.DLT 6 30
create_topic bank.transfer-reviews.DLT 6 30
create_topic bank.transfer-decisions.DLT 6 30
create_topic bank.transfer-outcomes.DLT 6 30
create_topic bank.transactions.DLT 6 30
create_topic bank.fraud-alerts.DLT 3 90
create_topic bank.onboarding-commands.DLT 6 30
create_topic bank.onboarding-replies.DLT 6 30
create_topic bank.onboarding-failures.DLT 6 30

"$KAFKA_BIN/kafka-topics.sh" --bootstrap-server "$BOOTSTRAP_SERVER" --list
