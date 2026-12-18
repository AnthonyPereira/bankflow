package com.bankflow.notification.domain.notification;

import java.util.UUID;

/**
 * Boîtes de réception des administrateurs, stockées dans {@code notifications.customer_id} comme
 * celles des clients : les identifiants sont fixes et réservés.
 */
public final class AdminInbox {

    /** Boîte commune à tous les administrateurs. */
    public static final UUID ALL = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    /** Boîte de l'administrateur de démonstration. */
    public static final UUID DEMO = UUID.fromString("00000000-0000-0000-0000-0000000000a2");

    private AdminInbox() {}

    /** Vrai si l'identifiant est une boîte de réception d'administrateur. */
    public static boolean isInbox(UUID customerId) {
        return ALL.equals(customerId) || DEMO.equals(customerId);
    }
}
