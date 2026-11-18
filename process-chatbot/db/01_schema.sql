-- Sample schema for the process chatbot (illustrative; replace with your real DDL).

CREATE TABLE process (
    id           BIGSERIAL PRIMARY KEY,
    name         VARCHAR(200) NOT NULL UNIQUE,
    process_type VARCHAR(10)  NOT NULL CHECK (process_type IN ('INPUT', 'OUTPUT')),
    team         VARCHAR(100) NOT NULL,
    status       VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    description  TEXT,
    created_at   TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at   TIMESTAMP    NOT NULL DEFAULT now()
);

-- Configuration of INPUT processes (load a file/source into BigQuery)
CREATE TABLE bq_load_config (
    process_id  BIGINT PRIMARY KEY REFERENCES process (id) ON DELETE CASCADE,
    gcp_project VARCHAR(100) NOT NULL,
    dataset     VARCHAR(100) NOT NULL,
    table_name  VARCHAR(100) NOT NULL,
    write_mode  VARCHAR(20)  NOT NULL CHECK (write_mode IN ('APPEND', 'TRUNCATE'))
);

-- Configuration of OUTPUT processes (BigQuery -> file export)
CREATE TABLE output_config (
    process_id     BIGINT PRIMARY KEY REFERENCES process (id) ON DELETE CASCADE,
    file_format    VARCHAR(20)  NOT NULL CHECK (file_format IN ('DELIMITED', 'FIXED_WIDTH', 'JSON', 'XML', 'EXCEL')),
    delimiter      VARCHAR(5),
    include_header BOOLEAN      NOT NULL DEFAULT TRUE,
    file_prefix    VARCHAR(100) NOT NULL,
    destination    VARCHAR(255) NOT NULL
);

-- Field layout used by OUTPUT processes
CREATE TABLE output_layout_field (
    id           BIGSERIAL PRIMARY KEY,
    process_id   BIGINT       NOT NULL REFERENCES process (id) ON DELETE CASCADE,
    position     INT          NOT NULL,
    column_name  VARCHAR(100) NOT NULL,
    data_type    VARCHAR(20)  NOT NULL,
    field_length INT,
    UNIQUE (process_id, position)
);

-- Links between processes: source feeds target
CREATE TABLE process_link (
    source_process_id BIGINT NOT NULL REFERENCES process (id) ON DELETE CASCADE,
    target_process_id BIGINT NOT NULL REFERENCES process (id) ON DELETE CASCADE,
    PRIMARY KEY (source_process_id, target_process_id)
);

CREATE TABLE process_run (
    id             BIGSERIAL PRIMARY KEY,
    process_id     BIGINT      NOT NULL REFERENCES process (id) ON DELETE CASCADE,
    status         VARCHAR(20) NOT NULL CHECK (status IN ('RUNNING', 'SUCCESS', 'FAILED')),
    started_at     TIMESTAMP   NOT NULL,
    finished_at    TIMESTAMP,
    rows_processed BIGINT
);

-- Flattened, read-only view the chatbot queries. The LLM only ever sees this shape.
CREATE VIEW v_process_summary AS
SELECT p.id                                              AS process_id,
       p.name                                            AS process_name,
       p.process_type,
       p.team,
       p.status,
       oc.file_format,
       oc.delimiter,
       bc.gcp_project || '.' || bc.dataset || '.' || bc.table_name AS bq_table,
       lr.status                                         AS last_run_status,
       lr.started_at                                     AS last_run_at
FROM process p
LEFT JOIN output_config  oc ON oc.process_id = p.id
LEFT JOIN bq_load_config bc ON bc.process_id = p.id
LEFT JOIN LATERAL (
    SELECT r.status, r.started_at
    FROM process_run r
    WHERE r.process_id = p.id
    ORDER BY r.started_at DESC
    LIMIT 1
) lr ON TRUE;
