CREATE SCHEMA desk;
CREATE TABLE desk.figures (name text, version int, definition jsonb NOT NULL, PRIMARY KEY (name, version));
CREATE TABLE desk.questions (id uuid PRIMARY KEY, person text NOT NULL, question text NOT NULL, status text NOT NULL, asked_at timestamptz NOT NULL, chosen uuid);

-- What was shown for a question, before there was a number. Saved first, and nobody may change it.
CREATE TABLE desk.offers (
  id uuid PRIMARY KEY, question_id uuid NOT NULL REFERENCES desk.questions, place int NOT NULL,
  figure text, version int, meaning jsonb, leaves_out text[] NOT NULL,        -- no figure: a query written for the question
  UNIQUE (question_id, place), UNIQUE (id, question_id), UNIQUE (id, figure, version),
  FOREIGN KEY (figure, version) REFERENCES desk.figures,
  CHECK ((figure IS NULL) = (meaning IS NULL) AND (figure IS NULL) = (version IS NULL)));
ALTER TABLE desk.questions ADD FOREIGN KEY (chosen, id) REFERENCES desk.offers (id, question_id), ADD UNIQUE (id, chosen);

-- An official row has a figure, and somebody who agreed: an owner by a sentence, or whoever asked by this question's chosen offer.
CREATE TABLE desk.results (
  id uuid PRIMARY KEY, question_id uuid NOT NULL REFERENCES desk.questions, login text NOT NULL, sql text NOT NULL,
  columns jsonb NOT NULL, rows jsonb NOT NULL, cut_off boolean NOT NULL, data_through date NOT NULL, ran_at timestamptz NOT NULL,
  figure text, version int, sentence text, offer uuid, official boolean GENERATED ALWAYS AS (figure IS NOT NULL) STORED,
  FOREIGN KEY (figure, version) REFERENCES desk.figures,
  FOREIGN KEY (question_id, offer) REFERENCES desk.questions (id, chosen),
  FOREIGN KEY (offer, figure, version) REFERENCES desk.offers (id, figure, version),
  CHECK ((figure IS NULL) = (version IS NULL)), CHECK (figure IS NULL OR num_nonnulls(sentence, offer) = 1));
GRANT USAGE ON SCHEMA desk TO desk_app;  GRANT SELECT, INSERT ON ALL TABLES IN SCHEMA desk TO desk_app;
GRANT UPDATE (status, chosen) ON desk.questions TO desk_app;
