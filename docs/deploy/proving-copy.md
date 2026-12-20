---
title: Start the proving copy afresh
description: Give an instance a new, empty proving copy by raising its proving epoch, what that costs, and what the next change says about it.
kind: guide
related: [concepts/changes.md, concepts/purpose-and-checks.md, reference/configuration.md]
---

# Start the proving copy afresh

The proving copy, `application-proving-<epoch>`, lives as long as the instance and keeps its own stored
data from one change to the next, so every new version is proven on records its predecessors wrote. To
give it an empty store, raise `FORGE_PROVING_EPOCH` by one and redeploy the core. The next change deploys
`application-proving-<epoch + 1>`, a new service with a new store, beside the old one.

## When to do it

- A failed version left records in the proving copy that later versions trip over. A version that never
  became the running application may still have stored records while it was being checked; the
  read-back only repeats checks from the last successful change, but the records stay.
- The proving copy's data has been damaged by hand.

## How

Set the variable in the core's descriptor and redeploy:

```json
{ "name": "FORGE_PROVING_EPOCH", "value": "2" }
```

```bash
ankka services deploy forge <image> -f deploy/service.json --project <project>
```

Do it while no change is in progress. The new epoch takes effect when the next change reaches
`proving`.

## What happens next

The next change has no records from an earlier version to read back: the read-back step says the
version was proven on fresh data only, and every acceptance check runs as usual. The topics the new
proving copy uses are prefixed `proving.<epoch>.`, so it shares none with the old one or with the running
application.

## The old proving copy

The instance never removes a proving copy. The old service and its store stay where they are until the
operator removes them with the platform's own tools:

```bash
ankka services delete application-proving-1 --project <project>
```
