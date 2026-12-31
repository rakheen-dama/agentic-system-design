create table if not exists orders (
    id       varchar primary key,
    customer varchar not null,
    seats    integer not null,
    paid     integer not null,
    refunded integer not null default 0 check (refunded between 0 and paid),
    version  integer not null default 1   -- up with every change: a yes counts for the version that was read
);
create table if not exists letters (
    id       varchar primary key,
    order_id varchar not null references orders,
    message  varchar not null,
    memory   varchar                      -- the conversation as LangChain4j's JSON; a call that waits is in it
);
create table if not exists cards (
    id      varchar primary key,
    letter  varchar not null references letters,
    request varchar not null              -- LangChain4j's ToolApprovalRequest, kept as it came
);
-- by hand only
create table if not exists refund_requests (
    id      varchar primary key,
    letter  varchar not null references letters,
    pounds  integer not null,
    status  varchar not null default 'OPEN' check (status in ('OPEN', 'YES', 'NO'))
);
