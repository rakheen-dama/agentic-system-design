-- Who may do what. The superuser is for the migrations and /reset; the rest of the app has these four.
create role assistant login password '${assistantPassword}';
create role writer    login password '${writerPassword}';
create role tidy_up   login password '${tidyUpPassword}';
create role eraser    login password '${eraserPassword}';

grant select on customer, message, sentence, subject, fact, place, period, remark, open_remark
  to assistant, writer, tidy_up, eraser;                    -- the assistant answers: it only reads

grant insert on customer, message, sentence, subject, fact, remark to writer;
grant update (state) on message to writer;
grant update (seen_at, struck_at, place) on fact to writer;
grant update (settled_at, settled_by, place) on remark to writer;

-- The pass that runs while nobody looks can point at a sentence. It can't write a fact, nor decide that the
-- answer step sees its remark, nor say which place a key belongs to.
grant insert (customer_id, subject, forgotten_through, sentence_id) on remark to tidy_up;

grant delete on sentence to eraser;
grant update (forgotten_through, forgotten_at) on subject to eraser;
