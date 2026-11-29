-- Versions of workflows written with the visual editor (the files of the repository are not stored here).
create table workflow_version (
    code         varchar(100)  not null,
    version      integer       not null,
    source       clob          not null,
    comment      varchar(1000) not null,
    status       varchar(20)   not null,
    origin       varchar(30)   not null,
    created_at   timestamp with time zone,
    updated_at   timestamp with time zone,
    published_at timestamp with time zone,
    primary key (code, version)
);
