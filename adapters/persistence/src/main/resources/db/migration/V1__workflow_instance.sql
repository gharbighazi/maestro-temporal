-- One row per workflow instance. The aggregate (order copy, node runs, journal) is stored as a JSON
-- document; the columns are only what the engine needs to query (status, next wake-up).
create table workflow_instance (
    id               uuid          primary key,
    workflow_code    varchar(100)  not null,
    workflow_version integer       not null,
    order_id         varchar(100)  not null,
    status           varchar(30)   not null,
    next_wake_up     timestamp with time zone,
    started_at       timestamp with time zone not null,
    document         clob          not null,
    version          bigint        not null
);

create index workflow_instance_wake_up on workflow_instance (status, next_wake_up);
