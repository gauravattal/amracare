-- DEV-010: reliable events between modules and to RabbitMQ.
--
-- event_publication : Spring Modulith's outbox. When a module publishes an event inside a transaction, a row per
--                     listener is written in that same transaction. It is marked complete when the listener (or the
--                     RabbitMQ send) succeeds. Incomplete rows are retried every minute and on restart, so an event
--                     is never lost even if the server stops mid-way. Schema = Modulith 2.0 "v2" structure.
-- processed_message : the inbox. A consumer records each event id it has handled, in the same transaction as its
--                     work, so a message delivered twice is handled once.
--
-- Both are system tables without row-level security: events carry ids (tenant, bill, patient), never names,
-- phone numbers or clinical text. Completed rows are kept (completion mode "update") and pruned by an owner job.

CREATE TABLE event_publication (
  id                     uuid        NOT NULL PRIMARY KEY,
  listener_id            text        NOT NULL,
  event_type             text        NOT NULL,
  serialized_event       text        NOT NULL,
  publication_date       timestamptz NOT NULL,
  completion_date        timestamptz,
  status                 text,
  completion_attempts    int,
  last_resubmission_date timestamptz
);
CREATE INDEX event_publication_serialized_event_hash_idx ON event_publication USING hash (serialized_event);
CREATE INDEX event_publication_by_completion_date_idx ON event_publication (completion_date);

CREATE TABLE processed_message (
  consumer      text        NOT NULL,
  message_id    uuid        NOT NULL,
  processed_at  timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (consumer, message_id)
);
CREATE INDEX ON processed_message (processed_at);

GRANT SELECT, INSERT, UPDATE ON event_publication TO amracare_app;
GRANT SELECT, INSERT ON processed_message TO amracare_app;
