-- Imogen's order. After a restart it is there already, and stays as it is.
insert into orders (id, customer, seats, paid)
select 'BW-3107', 'Imogen Hale', 6, 192 where not exists (select * from orders);
