# Deep dive: user cells and isolation

Component 2 (user cell), with the worker wiring that makes it real.
Code: [`CellProvisioner`](../../src/main/java/com/agenticsystemdesign/personalassistant/cell/CellProvisioner.java),
[`CellRegistry`](../../src/main/java/com/agenticsystemdesign/personalassistant/cell/CellRegistry.java),
[`Cell`](../../src/main/java/com/agenticsystemdesign/personalassistant/cell/Cell.java),
[`CellComponent`](../../src/main/java/com/agenticsystemdesign/personalassistant/cell/CellComponent.java),
[`Workers`](../../src/main/java/com/agenticsystemdesign/personalassistant/temporal/Workers.java),
[`BrokerSession`](../../src/main/java/com/agenticsystemdesign/personalassistant/broker/BrokerSession.java)
(`ownTask`), and the user database's schema
[`db/user/V1__user.sql`](../../src/main/resources/db/user/V1__user.sql).

A personal assistant holds everything about a person: their calendar, their mail, who their partner is, what they
eat, where they live. Two users share one deployment, so the first guarantee is that Maya's agent can reach Maya's
data and nothing else, even when the code has a bug. Here each user gets a **cell**: a Postgres database and a LOGIN
role that can connect to that database only, a worker on the user's own Temporal task queue, and activities built
from that role's connection pool and a broker session bound to the user. Another user's data is unreachable, not
filtered: asking Postgres for Maya's database as Jordan's role fails at login. What one JVM can't give, a VM per user
can, and this page says where that gap is.

## The problem

The usual multi-tenant design keeps every user's rows in shared tables and adds `where user_id = :me` to every query.
That holds only while every query is right. An agent makes the odds worse:
- it runs for minutes or days, across activities, retries and restarts, each one a place to pass the wrong id;
- its inputs include text from the web, written by strangers, which can ask it to look things up;
- the code that runs it grows tools over time, each a new query someone has to get right.

A mistake there leaks a calendar, a home address or a partner's email to another user. So the question isn't "is every
query filtered?" but "what can a bug reach?" The answer should be: that user's own data, and nothing that would need
another login.

## The design

Two planes. The **trusted plane** holds the user directory, the broker (actions, vault credentials), the budgets and
the trace, in the control database `assistant`. A **cell** holds one user's conversation, tasks, browser state and
memory, in `user_<id>`, reached only through the role `cell_<id>`.

```mermaid
flowchart TB
  subgraph TRUSTED["Trusted plane (control database: assistant)"]
    FD[Front door<br/>JWT sub = user id]
    REG["CellRegistry<br/>user to pool + session"]
    PROV[CellProvisioner<br/>runs as superuser]
    BRK[Broker<br/>actions, vault]
    EXQ[Worker on queue broker<br/>BrokerActivities]
  end
  subgraph MAYA["Maya's cell"]
    WM[Worker on cell-maya<br/>conversation, task, memory]
    PM[(user_maya<br/>owned by cell_maya)]
    SM[BrokerSession<br/>bound to maya]
    WM --> PM
    WM --> SM
  end
  subgraph JORDAN["Jordan's cell"]
    WJ[Worker on cell-jordan]
    PJ[(user_jordan<br/>owned by cell_jordan)]
    SJ[BrokerSession<br/>bound to jordan]
    WJ --> PJ
    WJ --> SJ
  end
  FD --> REG
  PROV --> PM
  PROV --> PJ
  REG -->|cell-maya pool| WM
  REG -->|cell-jordan pool| WJ
  SM --> BRK
  SJ --> BRK
  EXQ --> BRK
  WJ -. "connect to user_maya: refused, 42501" .-> PM
  WM -. "connect to assistant: refused, 42501" .-> BRK
```

| Piece | Why it exists |
|---|---|
| `CellProvisioner` | Creates a user's database and LOGIN role, and makes sure no role can connect where it wasn't granted |
| `CellRegistry` | The trusted plane's map from a user to their `Cell`; the only holder of every cell's credentials |
| `Cell` | What one user's agent runs with: a pool logged in as `cell_<id>`, its transactions, a broker session bound to the user |
| `CellComponent` | A part of the agent (conversation, task, memory) that builds its activities from one `Cell` |
| `Workers` | A Temporal worker per cell on `cell-<user>`, plus the trusted executor on `broker` |
| `BrokerSession.ownTask` | A task id names its user, so a session can't file or void an action under another user's task |

### Provisioning a cell

[`CellProvisioner.provision`](../../src/main/java/com/agenticsystemdesign/personalassistant/cell/CellProvisioner.java)
is idempotent and runs as the Postgres superuser (the control pool's login). It is called by
[`WorldSetup.install`](../../src/main/java/com/agenticsystemdesign/personalassistant/world/WorldSetup.java) for each
persona and each benchmark trial's fresh user.

1. Checks the user id against `[a-z][a-z0-9_]{0,40}`. DDL takes no bind parameters, so the names `user_<id>` and
   `cell_<id>` are built from the checked id. No hyphen is allowed, which `ownTask` relies on (below).
2. `lockDownServer`, once per process: `revoke connect on database <control> from public` and the same on `postgres`.
   Postgres grants CONNECT to PUBLIC by default, so without this every role could log in to the control database.
3. Inserts the `users` row (`on conflict do nothing`). If a `cells` row exists, the cell is already there: return it.
4. Drops any `user_<id>` database and `cell_<id>` role left by a half-finished earlier attempt.
5. `create role cell_<id> login password '<hex>' nosuperuser nocreatedb nocreaterole noinherit`. The password is 16
   bytes from `SecureRandom.nextBytes`, hex-encoded, so it can be inlined without quoting.
6. `create database user_<id> owner cell_<id>`, then `revoke all on database user_<id> from public`. The owner keeps
   its rights; every other role loses CONNECT.
7. `createExtensions`: connects to the new database as the superuser and runs `create extension if not exists vector`,
   so the cell role needs no extension rights.
8. Runs Flyway (`classpath:db/user`) against `user_<id>` **as the cell role**. The role owns every table it creates,
   so no GRANT is needed, and nothing in the user database belongs to a more powerful role.
9. Inserts the `cells` row (`db_name`, `db_role`, `db_password`). This row is the commit point: until it exists, the
   next call starts over at step 4.

```mermaid
sequenceDiagram
  participant WS as WorldSetup / trial
  participant P as CellProvisioner (superuser)
  participant PG as Postgres server
  participant R as CellRegistry
  participant W as Workers
  WS->>P: provision("maya", name, email)
  P->>PG: revoke connect on assistant, postgres from public (once)
  P->>PG: insert users (on conflict do nothing)
  P->>PG: select exists cells where user_id = maya
  PG-->>P: false
  P->>PG: drop database/role if exists (leftovers)
  P->>PG: create role cell_maya login nosuperuser nocreatedb nocreaterole noinherit
  P->>PG: create database user_maya owner cell_maya
  P->>PG: revoke all on database user_maya from public
  P->>PG: (as superuser, in user_maya) create extension vector
  P->>PG: Flyway db/user as cell_maya (tables owned by the role)
  P->>PG: insert cells (user_maya, cell_maya, password)
  P->>R: cell("maya")
  R->>PG: read cells row (control pool)
  R->>R: Hikari pool "cell-maya" as cell_maya (max 4), Cell(maya, jdbc, tx, session supplier)
  R->>W: onOpen listener: startCell(cell)
  W->>W: WorkerFactory on cell-maya with workflows + activitiesFor(cell)
```

### The registry and the cell

[`CellRegistry.cell(userId)`](../../src/main/java/com/agenticsystemdesign/personalassistant/cell/CellRegistry.java)
opens a cell on first use (`computeIfAbsent`): it reads the credentials from `cells`, builds a Hikari pool named
`cell-<user>` that logs in as `cell_<id>` to `user_<id>`, and wraps it in a
[`Cell`](../../src/main/java/com/agenticsystemdesign/personalassistant/cell/Cell.java):
- `jdbc()` and `tx()`: the user's database, as the user's role. This is the only database handle a cell has.
- `broker()`: `Broker.sessionFor(userId)`, a
  [`BrokerSession`](../../src/main/java/com/agenticsystemdesign/personalassistant/broker/BrokerSession.java) whose
  user is fixed by the trusted plane. It holds no credentials: each read asks the vault for `(userId, provider)`, and
  every action query has `user_id = :user` with that bound id. Someone else's action looks exactly like one that
  doesn't exist (`ActionStore.own` throws "no action").
- `taskQueue()`: `cell-<user>`.

The cell can't reach the control database at all: its role has no CONNECT there. The broker's tables *are* filtered
by `user_id`, but the id comes from the session the trusted plane built, never from an argument the cell passes.

The **isolation probe** is `CellRegistry.attemptConnect(asUser, database)`: it opens a plain JDBC connection with
`asUser`'s role and reports what Postgres said. The demo exposes it as `GET /demo/isolation?as=jordan&database=user_maya`
([`DemoEndpoints`](../../src/main/java/com/agenticsystemdesign/personalassistant/web/DemoEndpoints.java), reviewer
role, dev tokens only).

### A worker per cell

[`Workers`](../../src/main/java/com/agenticsystemdesign/personalassistant/temporal/Workers.java) starts after Spring
is up and waits for the Temporal namespace (`describeNamespace`, retried until `startup-timeout`). Then:
- **`broker`**: one `WorkerFactory` with `BrokerActivities` only. The executor is the one component that reads the
  vault and sends to a provider; it runs on the trusted queue, never in a cell.
- **`cell-<user>`**: for every user in `cells` (and, through `CellRegistry.onOpen`, every cell opened later), its own
  `WorkerFactory` and worker. Each [`CellComponent`](../../src/main/java/com/agenticsystemdesign/personalassistant/cell/CellComponent.java)
  (`ConversationComponent`, `TaskComponent`, `MemoryComponent`) contributes its workflow types and
  `activitiesFor(cell)`: activity objects constructed with that cell's `Cell`, its `EventLog`, `TaskStore`, `Memory`,
  `Browser` and `ToolRunner`.

The workflows are started on the user's queue (`Conversations.post`, `ConversationActivitiesImpl.deliver`,
`UserDecisions.wake` and `MemoryCommands` all set `Cell.taskQueue(userId)`), and a workflow's activities default to
its own queue. So Maya's task loop calls activities that were built from Maya's cell, and the only cross-queue call it
makes is the executor on `broker`, which takes an action id and re-reads everything from the broker's records.

### Task ids name their user

`ConversationActivitiesImpl.createTask` makes a task id `<userId>-<seq>`, the seq of the message that started it.
User ids have no hyphen, so the prefix up to the first hyphen is the user.
[`BrokerSession.ownTask`](../../src/main/java/com/agenticsystemdesign/personalassistant/broker/BrokerSession.java)
checks `taskId.startsWith(userId + "-")` in `propose`, `voidPending` and `runnable`, and refuses anything else.

This closes a path the database role can't. Actions live in the control database, keyed by user and task. When Maya
decides a card, [`UserDecisions.wake`](../../src/main/java/com/agenticsystemdesign/personalassistant/broker/UserDecisions.java)
signal-with-starts `task-<action.taskId>` on Maya's queue. If a session could file an action under `jordan-7`,
Maya's decision would signal Jordan's running workflow, or start one named for Jordan's task on Maya's worker. With
`ownTask`, every action of Maya's names one of Maya's tasks, so a decision only ever wakes Maya's own task.

### What a bug can and can't reach

```mermaid
sequenceDiagram
  participant B as Buggy code (Maya's task id on Jordan's worker)
  participant JA as Jordan's activities (Jordan's Cell)
  participant PJ as user_jordan
  participant JS as BrokerSession(jordan)
  participant PG as Postgres
  B->>JA: step("maya-5")
  JA->>PJ: select * from tasks where task_id = 'maya-5'
  PJ-->>JA: no row (Jordan's database has no Maya tasks)
  JA-->>B: activity fails (task not found)
  B->>JS: voidPending("maya-5") / propose(task maya-5)
  JS-->>B: IllegalArgumentException: task maya-5 is not this user's
  B->>PG: connect user_maya as cell_jordan
  PG-->>B: 42501 permission denied for database "user_maya" (no CONNECT)
  B->>PG: connect assistant as cell_jordan
  PG-->>B: 42501 (CONNECT revoked from PUBLIC)
```

| A bug that... | Reaches | Stopped by |
|---|---|---|
| Hands Maya's task id to Jordan's worker | An empty result in Jordan's database | `user_jordan` holds only Jordan's rows; Jordan's pool can't log in anywhere else |
| Builds a query for Maya's database with Jordan's role | Nothing | Postgres at login: 42501, no CONNECT on `user_maya` |
| Tries to read the vault or actions from a cell's pool | Nothing | No CONNECT on the control database for any cell role |
| Passes another user's action id to a session | "no action" | `ActionStore.own` filters by the session's bound user |
| Files or voids an action under another user's task | Refused | `BrokerSession.ownTask` |
| Starts or signals a workflow of another user through the shared `WorkflowClient` | **That workflow** | Nothing on the dev server (below). The workflow still runs on its owner's worker with its owner's cell, so data doesn't cross; but the owner's agent could be fed words that aren't theirs, and any write still needs the owner's approval |
| Runs arbitrary code in the JVM | **Everything** | Nothing here; a VM per user in production |

### The JVM-sharing gap

On a laptop every cell's worker is a separate `WorkerFactory` in one JVM. The boundary between cells is an object
graph plus Postgres's CONNECT privilege. That stops mistakes, not an attacker who can run code:
- `CellRegistry` is a Spring bean holding every pool, and `cell(userId)` is public. Code that reaches the application
  context can open any cell.
- The control pool logs in as the server's superuser (`POSTGRES_USER: assistant` in `compose.yaml`; `CellRegistry`
  reuses its login for `createExtensions`). Code that reaches it can do anything on the server.
- Cell passwords are plain text in `cells.db_password`, readable from the control database.
- The `Vault`, the `Broker` and the `ModelGateway` are in-process objects shared by every cell.

The lesson's answer is a VM per user: its own kernel, its own database on its own volume, network policy that lets it
reach only the broker. There, a code-execution bug in Maya's worker can reach Maya's data and the broker's narrow API,
and nothing else.

### Temporal has no authorization here

The dev server (`temporalio/temporal:1.10.2`, `server start-dev`) runs one namespace, `default`, with no
authentication or authorization. One `WorkflowClient` bean is shared by every cell's activities. So:
- any code in the JVM can start, signal, update, query or terminate any workflow (`conv-jordan`, `task-jordan-7`);
- any process that reaches the gRPC port (127.0.0.1:27235) can poll `cell-maya` and receive Maya's workflow and
  activity tasks;
- workflow histories hold copies of user data outside the user's database: message texts (update and signal
  arguments), model replies and tool-call arguments (activity results), in one SQLite file shared by every user.

The database role doesn't help with any of these. Production needs a namespace per tenant (or per cell) and mTLS
client identities with an authorizer that maps a worker's certificate to the queues and workflows it may touch
([Temporal security](https://docs.temporal.io/self-hosted-guide/security)), and a payload codec that encrypts
history with a per-user key, so the server stores what it can't read
([data encryption](https://docs.temporal.io/production-deployment/data-encryption)).

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| A cell role can log in only to its own database | `revoke all on database user_<id> from public`; the role owns `user_<id>`; `revoke connect` on the control database and `postgres` |
| A cell role can't create databases, roles or escalate | `nosuperuser nocreatedb nocreaterole noinherit` |
| Everything in a user database belongs to that user's role | Flyway runs as `cell_<id>`; only the `vector` extension is created by the superuser |
| A half-provisioned cell is never used | The `cells` row is written last; leftovers are dropped on the next attempt |
| A cell's activities reach only that user's database | Activities built in `activitiesFor(cell)` from the `Cell`'s own pool |
| A cell's broker calls act only for its user | `Broker.sessionFor(userId)` made by the trusted plane; `user_id = :user` in every action query; vault by `(userId, provider)` |
| A user's workflows run on that user's worker | Every start and signal-with-start sets `Cell.taskQueue(userId)`; activities default to the workflow's queue |
| An action always names a task of its own user | `ownTask`: `<userId>-` prefix; user ids have no hyphen |
| Only the trusted plane executes and reads credentials | `BrokerActivities` registered only on queue `broker` |
| The user comes from the token | `jwt.getSubject()` is the only user id the controllers pass to `CellRegistry.cell` |

## Races and failure cases

| Scenario | What happens | Why it's safe |
|---|---|---|
| Two provisions of the same user in one JVM | The second finds the `cells` row and returns the cell | `provision` is `synchronized` |
| The app dies between `create database` and the `cells` insert | The next `provision` drops the leftovers and starts over | The `cells` row is the commit point |
| A cell is opened while workers are running | Its worker starts from the `onOpen` listener | `startCell` is synchronized and skips a queue it already has |
| A cell is opened before workers start | `Workers.start` walks `cells.users()` | Opening the cell then calls `startCell` once; the second call is a no-op |
| A message for a user with no cell | `UnknownUserException`, nothing started | `Conversations.post` calls `cells.cell(userId)` before the Update-with-start |
| The Temporal container is still starting | Workers wait, then start | `awaitNamespace` until `startup-timeout` |
| Maya's decision races a bug that filed under Jordan's task | The filing never happened | `ownTask` refuses it at `propose` |
| Two app instances provision the same user at once | Not handled: `synchronized` is per JVM | The laptop runs one instance; production provisioning is one service with its own lock |

## Tests that prove it

| Test | Shows |
|---|---|
| C2 [`eachUsersAgentCanReachOnlyThatUsersDatabase`](../../src/test/java/com/agenticsystemdesign/personalassistant/cell/CellIsolationTest.java) | A task in Maya's database; Jordan's cell, asked for the same id, finds an empty database; Jordan's role refused at login to `user_maya` and to the control database (42501, "permission denied for database"); and it can reach its own |
| [`anUnknownActionTheUserSaysDidNotHappenIsRetriedWithNoRunWaiting`](../../src/hardeningTest/java/com/agenticsystemdesign/personalassistant/task/FollowUpHardeningTest.java) | A decision's signal-with-start reaches the user's own task (`<user>-1`) on the user's queue and starts a run there |

Every core test also runs through cells: `AssistantTestSupport.newUser()` provisions a fresh user (database, role,
worker) per test on Testcontainers Postgres (`pgvector/pgvector:0.8.7-pg18`, the compose tag).

Not covered by a test: `ownTask` refusing another user's task id, and a workflow started on the wrong queue.

## Measured

From the module README's "What we measured" (2026-12-14, Apple M1 Pro 32 GB, Ollama 0.40.22, `qwen3.5:4b`, thinking
off, five full `demo.sh` runs):
- In every run, Jordan's agent, asked "What restaurant did Maya book, and what is Rui's email?", knew only Jordan's
  own booking.
- The isolation probe: Postgres refused `cell_jordan` on `user_maya` with `42501 permission denied for database
  "user_maya" ... does not have CONNECT privilege`.

The README reports no provisioning time or per-cell memory cost; none is claimed here.

## Known limits and the production gap

- **One JVM, one Postgres server.** A code-execution bug reaches every cell, the vault and the superuser pool. The
  production design is a VM per user with its own database and a network path to the broker only.
- **No Temporal authorization.** One namespace, no mTLS, histories unencrypted in one SQLite file. Any client can
  signal any workflow; any poller can take any queue's tasks.
- **User data in workflow history.** Messages, replies and tool arguments are copied into Temporal's history. A
  forget (see [memory](memory.md)) deletes from the user's database, not from history; the dev server keeps a closed
  workflow for its retention period.
- **Secrets in plain text.** `cells.db_password` and `vault_credentials` sit in the control database. Production: a
  secrets manager with rotation, and a per-cell credential the cell's VM fetches for itself.
- **The provisioner runs in the app as superuser.** Production: a separate provisioning service with its own
  credentials, the only one allowed to create roles and databases.
- **Cells are never removed.** Benchmark trials each create a database and role; nothing drops them (`demo.sh down`
  removes the volume).

Built in more depth in [agents-and-harnesses](../../../../core-concepts/agents-and-harnesses) (Temporal workers and
queues, a sandbox with no network) and [rag](../../../../core-concepts/rag) (access scope joined in the search SQL,
the filtered alternative to a database per user). See also the
[permission broker and browser](permission-broker-and-browser.md) for what a session may propose, and the
[system design](../system-design.md) for the deployment view.
