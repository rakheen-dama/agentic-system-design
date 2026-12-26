-- The customer file: pointers from a subject to a sentence. No words, and no ends.
create table subject (                                      -- seven rows per customer
  customer_id text references customer,
  name text check (name in ('ADDRESS', 'ACCESS', 'PARKING', 'CONTACT', 'TIMES', 'PIANO', 'PITCH')),
  forgotten_through bigint not null default 0,              -- the seal: the newest sentence at the click
  forgotten_at timestamptz,
  primary key (customer_id, name), unique (customer_id, name, forgotten_through));

create table fact (
  fact_id bigint generated always as identity primary key,  -- also the order in which we learned it
  customer_id text not null, subject text not null, forgotten_through bigint not null,
  sentence_id bigint,                                       -- empty once the sentence is forgotten
  starts_on date not null,
  place int check (place > 0),                              -- 1 is the first we heard of; each move adds one
  seen_at timestamptz, struck_at timestamptz,               -- a person saw it, or took it back
  foreign key (customer_id, subject, forgotten_through)
    references subject (customer_id, name, forgotten_through) on update cascade,
  foreign key (sentence_id, customer_id)
    references sentence (sentence_id, customer_id) on delete set null (sentence_id),
  constraint said_after_the_forget check (sentence_id > forgotten_through),
  constraint a_key_belongs_to_a_place
    check ((place is not null) = (subject in ('ADDRESS', 'ACCESS', 'PARKING'))));

-- The same click twice is one fact. A sentence may tell the key of two houses, but one address for one day.
create unique index already_on_file on fact (sentence_id, subject, starts_on,
  (case when subject = 'ADDRESS' then 0 else coalesce(place, 0) end)) where struck_at is null;

create view place as                                        -- a later place begins with its first address
select customer_id, place, min(starts_on) as begins from fact
where subject = 'ADDRESS' and place > 1 and struck_at is null group by customer_id, place;

create view period as                                       -- a fact ends where the next one begins
select f.fact_id, f.customer_id, f.subject, f.sentence_id, f.place, f.seen_at,
       greatest(f.starts_on, p.begins) as begins, e.starts_on as ends, e.fact_id as ended_by
from fact f left join place p using (customer_id, place) left join lateral (
  select n.fact_id, n.starts_on from fact n
  where n.customer_id = f.customer_id and n.struck_at is null
    and ((n.subject = f.subject and n.place is not distinct from f.place        -- the next one, same place
            and n.fact_id > f.fact_id)
      or (n.subject = 'ADDRESS' and n.place > f.place))                         -- or the next place
  order by n.starts_on, n.fact_id limit 1) e on true
where f.struck_at is null and (p.begins is not null or coalesce(f.place, 1) = 1);

create table remark (                                       -- said, and not settled: for a person
  remark_id bigint generated always as identity primary key,
  customer_id text not null, subject text not null, forgotten_through bigint not null,
  sentence_id bigint not null,
  in_file boolean not null default false,                   -- may the answer step see it?
  place int check (place > 0),                              -- of a key or a parking space; empty: which one?
  settled_at timestamptz,                                   -- a person said no,
  settled_by bigint references fact,                        -- or made this fact of it
  foreign key (customer_id, subject, forgotten_through)
    references subject (customer_id, name, forgotten_through) on update cascade,
  foreign key (sentence_id, customer_id) references sentence (sentence_id, customer_id) on delete cascade,
  constraint remark_said_after_the_forget check (sentence_id > forgotten_through),
  unique (sentence_id, subject));

create view open_remark as                                  -- a remark whose fact was struck is open again,
select r.* from remark r left join fact f on f.fact_id = r.settled_by
where (r.settled_at is null or f.struck_at is not null)     -- unless the sentence is on file all the same
  and not exists (select from fact n where n.sentence_id = r.sentence_id and n.subject = r.subject
                                       and n.struck_at is null);

create index on fact (customer_id, subject);
create index on fact (sentence_id);
create index on remark (customer_id);

create function refuse() returns trigger language plpgsql as $$ begin
  raise exception '%', tg_name using errcode = 'check_violation'; end $$;
create trigger the_seal_only_rises before update on subject for each row
  when (new.forgotten_through < old.forgotten_through) execute function refuse();
create trigger a_new_fact_has_a_sentence before insert on fact for each row
  when (new.sentence_id is null) execute function refuse();
create trigger a_line_without_words_is_not_struck before update of struck_at on fact for each row
  when (new.sentence_id is null and new.struck_at is not null) execute function refuse();
