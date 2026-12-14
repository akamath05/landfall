-- One table for every object type; the ontology decides what goes in properties.
create table objects (
    type        text        not null,
    id          text        not null,
    title       text        not null,
    properties  jsonb       not null,
    geometry    jsonb,
    updated_at  timestamptz not null default now(),
    primary key (type, id)
);

create table links (
    link_type   text  not null,
    from_id     text  not null,
    to_id       text  not null,
    properties  jsonb,
    primary key (link_type, from_id, to_id)
);

-- Following a link backwards (county -> hospitals) uses this.
create index links_reverse on links (link_type, to_id);

-- Every action that changed an object: who, what, when, and the values before and after.
create table action_log (
    id           bigserial   primary key,
    action_type  text        not null,
    object_type  text        not null,
    object_id    text        not null,
    actor        text        not null,
    parameters   jsonb       not null,
    before       jsonb       not null,
    after        jsonb       not null,
    created_at   timestamptz not null default now()
);

create index action_log_object on action_log (object_type, object_id, created_at desc);

-- Objects changed in Postgres whose search copy still needs updating. Written in the
-- same transaction as the change, removed once Elasticsearch has the new version.
create table search_outbox (
    type       text        not null,
    id         text        not null,
    queued_at  timestamptz not null default now(),
    primary key (type, id)
);
