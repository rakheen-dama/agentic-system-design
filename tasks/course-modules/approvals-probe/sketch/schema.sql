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
create table if not exists cards (        -- one card, one refund: a yes is for this amount on this order
    id       varchar primary key,
    letter   varchar not null references letters,
    order_id varchar not null references orders,
    pounds   integer not null,
    open     boolean not null default true,
    request  varchar                      -- LangChain4j's ToolApprovalRequest as it came; null by hand
);
