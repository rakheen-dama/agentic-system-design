-- An assistant turn as Claude needs it back while a tool loop goes on (its signed thinking), or null.
alter table task_messages add column replay text;
