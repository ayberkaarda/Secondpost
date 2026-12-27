-- The trace of the request that brought the message (W3C traceparent), so that each attempt appears in it.
alter table message add column trace text check (length(trace) = 55);
