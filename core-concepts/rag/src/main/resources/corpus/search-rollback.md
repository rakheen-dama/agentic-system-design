---
id: search-rollback
title: Search service rollback
kind: runbook
groups: [engineering]
contextualize: false
---
# Search service rollback

## When to use it

The search service powers invoice and customer lookup in the merchant dashboard. Roll it back when a new release raises search latency above 800 ms at p95, returns empty results for known queries, or fails its health checks. Any engineer on the search rota can run it; tell `#search` before you start.

## Steps

1. Confirm the live release: `shipctl status --service search`.
2. Pick the previous healthy tag with `shipctl history --service search --healthy`.
3. Roll back without rebuilding the index:

   ```
   shipctl rollback --service search --to <tag> --reindex=false
   ```

4. Run the smoke queries in the search dashboard and check that results come back.

The index format rarely changes between releases, so `--reindex=false` is the normal choice. If the release notes say the index format changed, drop the flag; a full reindex takes about 40 minutes, and search serves stale results until it ends.

## Afterwards

Post the tag in `#search` and open a ticket for the release owner. A search rollback is not customer-facing unless results were empty for more than ten minutes. If they were, raise it as SEV-2 and write a postmortem, because merchants who cannot find invoices often assume they are lost.
