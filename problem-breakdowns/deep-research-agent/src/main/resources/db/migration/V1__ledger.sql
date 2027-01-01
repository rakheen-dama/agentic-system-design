-- Code judges; the ledger keeps what it judged, and can't be changed. AttemptsTest shows what it refuses.
create table page (                                    -- one row each time a page is fetched for a question
    id        int  generated always as identity primary key,
    url       text not null,
    site      text not null,                           -- whose page it is: code takes it from the address
    title     text not null,
    author    text not null,
    published date,                                    -- null: the page doesn't say
    body      text not null,                           -- as it was fetched
    fetched   timestamptz not null default now()
);
create table sentence (                                -- cut by code, before any model reads the page
    page  int  not null references page,
    nr    int  not null check (nr > 0),                -- the title is the first
    words text not null check (words <> ''),
    primary key (page, nr)
);
create function stands_on_the_page() returns trigger language plpgsql set search_path = public, pg_temp as $$
begin
    if not exists (select from page where id = new.page and (title = new.words or strpos(body, new.words) > 0)) then
        raise exception 'page % has no such sentence', new.page;
    end if;
    return new;
end $$;
create trigger stands_on_the_page before insert on sentence for each row execute function stands_on_the_page();

-- What a person asked. The list is written with the report, in one transaction, and nothing is added to it.
create table report (
    id     int  generated always as identity primary key,
    asks   text not null,
    sold   text not null,                              -- what somebody could sell here: "street lights"
    on_day date not null,
    since  date not null                               -- older pages aren't used
);
create table question (
    report int  not null references report,
    nr     int  not null,
    words  text not null,
    kind   text not null check (kind in ('PERCENT', 'YES_NO')),
    holds  text[] not null check (cardinality(holds) > 0),  -- a page without any of these words isn't read
    primary key (report, nr)
);

-- What came of a question: one transaction writes this row and everything below it, and then it is closed.
create table result (
    report   int  not null,
    question int  not null,
    ended    text not null check (ended in ('SEARCHED', 'RUN_LIMIT', 'NO_MODEL')),
    primary key (report, question),
    foreign key (report, question) references question
);
create table search (
    report   int  not null,
    question int  not null,
    nr       int  not null,
    words    text not null,
    brought  int  not null,                            -- pages that have their place because of this search
    primary key (report, question, nr),
    foreign key (report, question) references result
);
create table found_page (                              -- what became of every page that a search brought
    report   int  not null,
    question int  not null,
    page     int  not null references page,
    search   int  not null,
    outcome  text not null check (outcome in ('ANSWERS', 'NOTHING_ABOUT_IT', 'UNREADABLE', 'NOT_READ',
                                              'NONE_OF_ITS_WORDS', 'TOO_LONG', 'TOO_OLD', 'NO_DATE')),
    answer   text check (answer ~ '^(100|[0-9]{1,2})$' or answer in ('YES', 'NO', 'OPEN')),
    says     int,                                      -- sentences of this page: what answers, how it was found out, who paid
    how      int,
    how_too  int,
    paid     int,
    found_by text check (found_by in ('THIS_PAGE', 'SOMEBODY_ELSE', 'NOT_SAID')),
    sells    boolean,
    standing text check (standing in ('COUNTS', 'READ_IT_YOURSELF', 'SELLS_IT', 'SAID_BEFORE', 'COULD_BE_THE_SAME',
                                      'NEWER_FINDING', 'TAKEN_BACK', 'IN_DOUBT', 'PASSES_IT_ON', 'DOESNT_SAY_HOW')),
    because  int references page,                      -- the page that said it before, or says something newer
    primary key (report, question, page),
    foreign key (report, question, search) references search,
    foreign key (page, says)    references sentence,
    foreign key (page, how)     references sentence,
    foreign key (page, how_too) references sentence,
    foreign key (page, paid)    references sentence,
    -- what a standing says about its own row: which page is the reason, and what nobody counts without
    check (because is not null or standing is null
           or standing not in ('SAID_BEFORE', 'COULD_BE_THE_SAME', 'NEWER_FINDING', 'IN_DOUBT')),
    check (standing is distinct from 'COUNTS'
           or found_by = 'THIS_PAGE' and how is not null and not sells and answer <> 'OPEN'),
    check (num_nonnulls(answer, says, found_by, sells, standing) = case outcome when 'ANSWERS' then 5 else 0 end)
);
create table asked_again (                             -- does a newer page of the same house take it back?
    report   int  not null,
    question int  not null,
    page     int  not null,
    newer    int  not null references page,
    word     text not null check (word in ('TAKEN_BACK', 'STANDS', 'ABOUT_SOMETHING_ELSE', 'UNREADABLE',
                                           'NOT_ASKED', 'TOO_LONG')),
    sentence int,
    nr       int  not null check (nr > 0),             -- of two from one day, the one that was asked first decides
    check (sentence is not null or word not in ('TAKEN_BACK', 'STANDS')),
    primary key (report, question, page, newer),
    unique (report, question, page, nr),
    foreign key (report, question, page) references found_page,
    foreign key (newer, sentence) references sentence
);

-- A row is only written in the transaction that wrote the row above it: a page, a list, a question's result.
create function closed() returns trigger language plpgsql set search_path = public, pg_temp as $$
begin
    if tg_table_name = 'sentence' then
        perform from page where id = new.page and xmin = pg_current_xact_id()::xid;
    elsif tg_table_name = 'question' then
        perform from report where id = new.report and xmin = pg_current_xact_id()::xid;
    else
        perform from result
         where report = new.report and question = new.question and xmin = pg_current_xact_id()::xid;
    end if;
    if not found then raise exception 'nothing is added to a % afterwards', tg_table_name; end if;
    return new;
end $$;
create trigger closed before insert on sentence    for each row execute function closed();
create trigger closed before insert on question    for each row execute function closed();
create trigger closed before insert on search      for each row execute function closed();
create trigger closed before insert on found_page  for each row execute function closed();
create trigger closed before insert on asked_again for each row execute function closed();

-- Every page that a search brought has its place, no page more, and a question that was searched has a search.
create function none_is_missing() returns trigger language plpgsql set search_path = public, pg_temp as $$
begin
    if new.brought <> (select count(*) from found_page f
                       where (f.report, f.question, f.search) = (new.report, new.question, new.nr)) then
        raise exception 'search % of question % brought % pages, and not every one has its place',
            new.nr, new.question, new.brought;
    end if;
    return null;
end $$;
create constraint trigger none_is_missing after insert on search
    deferrable initially deferred for each row execute function none_is_missing();
create function none_too_many() returns trigger language plpgsql set search_path = public, pg_temp as $$
begin
    if (select brought from search s where (s.report, s.question, s.nr) = (new.report, new.question, new.search))
       <> (select count(*) from found_page f
           where (f.report, f.question, f.search) = (new.report, new.question, new.search)) then
        raise exception 'search % of question % brought another number of pages', new.search, new.question;
    end if;
    return null;
end $$;
create constraint trigger none_too_many after insert on found_page
    deferrable initially deferred for each row execute function none_too_many();
create function searched() returns trigger language plpgsql set search_path = public, pg_temp as $$
begin
    if new.ended = 'SEARCHED'
       and not exists (select from search where report = new.report and question = new.question) then
        raise exception 'question % was not searched', new.question;
    end if;
    return null;
end $$;
create constraint trigger searched after insert on result
    deferrable initially deferred for each row execute function searched();

-- The app adds and reads. The tables belong to the login that migrates. Each is named: "all tables" would take in Flyway's own.
create role app login password '${appPassword}';     -- a hash: SQL text ends up in errors and logs
grant select, insert on page, sentence, report, question, result, search, found_page, asked_again to app;
