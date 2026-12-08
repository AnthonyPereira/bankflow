export type NotificationType =
  'DEPOSIT_COMPLETED' | 'WITHDRAWAL_COMPLETED' | 'TRANSFER_SENT' | 'TRANSFER_RECEIVED';

export interface AppNotification {
  id: string;
  type: NotificationType;
  subject: string;
  content: string;
  createdAt: string;
  read: boolean;
}

export interface UnreadCount {
  unread: number;
}

export const NOTIFICATIONS_PAGE_SIZE = 20;
