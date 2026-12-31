create table if not exists orders (
    id       varchar primary key,
    customer varchar not null,
    seats    integer not null,
    paid     integer not null,
    refunded integer not null default 0 check (refunded between 0 and paid),
    version  integer not null default 1   -- up with every change: a yes is for the version that was read
);
create table if not exists letters (
    id       varchar primary key,
    form     varchar not null,            -- who answers it: page, ours or by-hand
    order_id varchar not null references orders,
    message  varchar not null,
    memory   varchar                      -- the conversation as LangChain4j's JSON; a call that waits is in it
);
create table if not exists cards (
    id       varchar primary key,
    letter   varchar not null references letters,
    asks     varchar not null,            -- what a person reads: refund {amount=64}
    request  varchar not null,            -- what goes on after a yes: LangChain4j's request, or by hand the pounds
    said     varchar,                     -- null: open. YES or NO, written before anything runs
    result   varchar                      -- what came of it. null after a YES: the till hasn't answered, so nothing is paid
);
