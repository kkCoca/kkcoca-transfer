/*==============================================================*/
/* WP13 SQLite Control Tables: Test Schema                       */
/*==============================================================*/

CREATE TABLE IF NOT EXISTS DT_TRANSFER_TASK
(
    ID                   integer primary key,
    TASK_NAME            varchar(128),
    MODULE               varchar(64) NOT NULL,
    ROOT_TABLE           varchar(128) NOT NULL,
    ROOT_OBJECT_TYPE     varchar(128) NOT NULL,
    FILTER_CONDITION     text,
    TOTAL_BATCH_COUNT    integer DEFAULT 0,
    SUCCESS_BATCH_COUNT  integer DEFAULT 0,
    FAILED_BATCH_COUNT   integer DEFAULT 0,
    STATUS               varchar(32) NOT NULL,
    FAIL_REASON          text,
    START_TIME           timestamp,
    END_TIME             timestamp,
    CREATE_TIME          timestamp NOT NULL,
    UPDATE_TIME          timestamp NOT NULL
);

CREATE TABLE IF NOT EXISTS DT_TRANSFER_BATCH
(
    ID                   integer primary key,
    TASK_ID              integer NOT NULL,
    BATCH_NO             integer NOT NULL,
    MODULE               varchar(64) NOT NULL,
    ROOT_TABLE           varchar(128) NOT NULL,
    ROOT_OBJECT_TYPE     varchar(128) NOT NULL,
    ROOT_IDS             text NOT NULL,
    BATCH_SIZE           integer NOT NULL,
    STATUS               varchar(32) NOT NULL,
    RETRY_COUNT          integer DEFAULT 0,
    WORKER_ID            varchar(128),
    CLAIM_TIME           timestamp,
    FAIL_STAGE           varchar(32),
    FAIL_REASON          text,
    START_TIME           timestamp,
    END_TIME             timestamp,
    CREATE_TIME          timestamp NOT NULL,
    UPDATE_TIME          timestamp NOT NULL
);

CREATE TABLE IF NOT EXISTS DT_TRANSFER_ITEM
(
    ID                   integer primary key,
    TASK_ID              integer NOT NULL,
    BATCH_ID             integer NOT NULL,
    OBJECT_TYPE          varchar(128) NOT NULL,
    TABLE_NAME           varchar(128) NOT NULL,
    OBJECT_IDS           text,
    FILTER_PROPERTY      varchar(128),
    FILTER_VALUES        text,
    READ_COUNT           integer DEFAULT 0,
    WRITE_COUNT          integer DEFAULT 0,
    SYNC_STATUS          varchar(32) NOT NULL,
    VERIFY_STATUS        varchar(32) NOT NULL,
    VERIFY_MESSAGE       text,
    CLEAN_STATUS         varchar(32) NOT NULL,
    CLEAN_COUNT          integer DEFAULT 0,
    CLEAN_OFFSET         integer DEFAULT 0 NOT NULL,
    FAIL_REASON          text,
    RETRY_COUNT          integer DEFAULT 0,
    CREATE_TIME          timestamp NOT NULL,
    UPDATE_TIME          timestamp NOT NULL
);
CREATE TABLE IF NOT EXISTS DT_TRANSFER_INDEX_CONTROL
(
    ID                   integer primary key,
    STATUS               varchar(32) NOT NULL,
    INDEX_COUNT          integer DEFAULT 0 NOT NULL,
    DROPPED_COUNT        integer DEFAULT 0 NOT NULL,
    RESTORED_COUNT       integer DEFAULT 0 NOT NULL,
    INDEX_DEFINITION_JSON        text NOT NULL,
    FAIL_REASON          text,
    CREATE_TIME          timestamp NOT NULL,
    UPDATE_TIME          timestamp NOT NULL
);

CREATE INDEX IF NOT EXISTS IDX_DT_INDEX_CONTROL_STATUS ON DT_TRANSFER_INDEX_CONTROL(STATUS, UPDATE_TIME);
