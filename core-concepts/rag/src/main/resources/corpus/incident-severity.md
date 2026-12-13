---
id: incident-severity
title: Incident severity levels
kind: reference
groups: [engineering]
contextualize: false
---
# Incident severity levels

## The levels

| Level | Meaning | Example |
|---|---|---|
| SEV-1 | Money or data is wrong, or most merchants cannot work | Journal balances wrong; payments refused for everyone |
| SEV-2 | A major feature is down or badly slow for many merchants | Invoice emails not sent; dashboard search empty |
| SEV-3 | A minor feature is broken, or a major one for a few merchants | Proration wrong for one plan |
| SEV-4 | Cosmetic or internal only | A dashboard chart is blank |

## What each level triggers

SEV-1 and SEV-2 get an incident commander, a status page entry and a postmortem. SEV-1 also pages the head of engineering and starts customer comms within 30 minutes. SEV-3 gets a ticket and a postmortem only if it recurs. SEV-4 is a ticket.

## Changing the level

Anyone in the incident can raise the level; only the incident commander lowers it. Raise early: when in doubt between two levels, pick the higher one. A deploy-related incident that touches balances is SEV-1 even if it lasted minutes, because reconciling the books afterwards is the expensive part.
