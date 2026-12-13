---
id: notifications-rollback
title: Notifications service rollback
kind: runbook
groups: [engineering]
contextualize: false
---
# Notifications service rollback

## When to use it

The notifications service sends invoice emails, payment receipts and dunning reminders. Roll it back when a release sends duplicate or malformed messages, or when its health checks fail. Duplicate emails are customer-facing, so act fast and tell `#support` as well as `#notifications`.

## Steps

1. Pause the outgoing queues so nothing else is sent while you work:

   ```
   shipctl rollback --service notifications --to <tag> --pause-queues
   ```

   The `--pause-queues` flag holds the email and SMS queues for the length of the rollback and releases them when the old release reports healthy.
2. Check the queue depth on the notifications dashboard. A depth that keeps growing after the release is back means the queues did not resume; resume them with `shipctl queues resume --service notifications`.
3. Check the send log for duplicates sent in the last hour and give the list to support.

## Notes

Messages held during a rollback are sent once the queues resume, not dropped. Never purge the queues to speed things up: receipts are a legal record for some merchants. If the queues hold more than 50,000 messages after the rollback, ask SRE to raise the send rate for an hour rather than let the backlog drain slowly.
