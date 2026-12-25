CREATE SCHEMA desk;
CREATE TABLE desk.figures (name text, version int, definition jsonb NOT NULL, PRIMARY KEY (name, version));
CREATE TABLE desk.questions (id uuid PRIMARY KEY, person text NOT NULL, question text NOT NULL, outcome jsonb NOT NULL, asked_at timestamptz NOT NULL);
CREATE TABLE desk.results (
  id uuid PRIMARY KEY, question_id uuid NOT NULL REFERENCES desk.questions, login text NOT NULL, sql text NOT NULL,
  columns jsonb NOT NULL, rows jsonb NOT NULL, cut_off boolean NOT NULL, data_through date NOT NULL, ran_at timestamptz NOT NULL,
  figure text, version int, official boolean GENERATED ALWAYS AS (figure IS NOT NULL) STORED,
  FOREIGN KEY (figure, version) REFERENCES desk.figures, CHECK ((figure IS NULL) = (version IS NULL)));
GRANT USAGE ON SCHEMA desk TO desk_app;  GRANT SELECT, INSERT ON ALL TABLES IN SCHEMA desk TO desk_app;
GRANT UPDATE (outcome) ON desk.questions TO desk_app;
