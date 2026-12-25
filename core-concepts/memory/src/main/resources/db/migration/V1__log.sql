-- The message log: the only place with the customer's words. A sentence is never edited; only the eraser deletes one.
create table customer (customer_id text primary key, name text not null);

create table message (                                      -- its words are its sentences, and nowhere else
  message_id bigint generated always as identity primary key,
  customer_id text not null references customer,
  said_at timestamptz not null,
  said_on date generated always as ((said_at at time zone 'UTC')::date) stored,
  state text not null default 'UNREAD' check (state in ('UNREAD', 'READ', 'UNREADABLE')),
  unique (message_id, customer_id));

create table sentence (
  sentence_id bigint generated always as identity primary key,
  message_id bigint not null, customer_id text not null,
  text text not null check (octet_length(text) between 1 and 180 and text !~ '[[:cntrl:]]'),
  search tsvector generated always as (to_tsvector('english', text)) stored,
  foreign key (message_id, customer_id) references message (message_id, customer_id),
  unique (sentence_id, customer_id));

create index on message (customer_id);
create index on sentence (customer_id);
create index on sentence (message_id);
