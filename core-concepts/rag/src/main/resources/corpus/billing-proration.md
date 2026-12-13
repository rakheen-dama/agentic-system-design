---
id: billing-proration
title: Billing proration reference
kind: reference
groups: [engineering]
contextualize: false
---
# Billing proration reference

## When billing prorates

Billing prorates when a subscription changes in the middle of a period: an upgrade, a downgrade, a change in seat count, or a cancellation with a refund policy. It does not prorate trials, one-off charges or changes that take effect at the next renewal.

## How the amount is computed

Proration is computed per second of the period. For a change at time `t` in a period from `start` to `end`:

```
unused  = old_price * (end - t) / (end - start)
new_due = new_price * (end - t) / (end - start)
charge  = new_due - unused
```

A positive result becomes a line item on the next invoice; a negative one becomes a credit. Amounts are rounded half-even to the currency's minor unit, once, at the end.

## Edge cases

- Several changes in one period are prorated one by one, in the order they happened.
- A change back to the original plan in the same period cancels out, apart from rounding.
- Proration never creates an invoice by itself; it waits for the next one, unless the merchant has "invoice immediately" turned on.

## Where it lives

The `ProrationCalculator` in the billing service owns this logic, and its tests list every edge case above. Change it only with a billing owner in the review. If a merchant disputes a prorated amount, support can show the calculation line by line from the invoice's proration details panel.
