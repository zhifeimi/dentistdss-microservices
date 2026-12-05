-- ---------------------------------------------------------------------------
-- SMS and push delivery were never implemented: notification-service only
-- logged them and marked them SENT. Record them as undelivered. read_at is
-- left alone, so unread counts don't change.
-- ---------------------------------------------------------------------------

update notifications
set status = 'FAILED',
    sent_at = null
where type in ('SMS', 'PUSH')
  and status in ('SENT', 'READ');
