-- Fictional sample data for local development.
INSERT INTO process (name, process_type, team, status, description) VALUES
 ('load_orders_bq',      'INPUT',  'SALES',   'ACTIVE',   'Loads daily orders into BigQuery'),
 ('load_customers_bq',   'INPUT',  'CRM',     'ACTIVE',   'Loads customer master into BigQuery'),
 ('load_invoices_bq',    'INPUT',  'FINANCE', 'ACTIVE',   'Loads invoices into BigQuery'),
 ('load_products_bq',    'INPUT',  'SALES',   'INACTIVE', 'Legacy product catalogue load'),
 ('export_orders_csv',   'OUTPUT', 'SALES',   'ACTIVE',   'Daily orders export, comma delimited'),
 ('export_orders_pipe',  'OUTPUT', 'SALES',   'ACTIVE',   'Orders export for partner, pipe delimited'),
 ('export_customers_fw', 'OUTPUT', 'CRM',     'ACTIVE',   'Customer export, fixed-width layout'),
 ('export_invoices_json','OUTPUT', 'FINANCE', 'ACTIVE',   'Invoice feed as JSON'),
 ('export_products_xml', 'OUTPUT', 'SALES',   'INACTIVE', 'Product feed as XML');

INSERT INTO bq_load_config (process_id, gcp_project, dataset, table_name, write_mode)
SELECT id, 'demo-proj', 'sales_ds', 'orders', 'APPEND'   FROM process WHERE name = 'load_orders_bq'
UNION ALL
SELECT id, 'demo-proj', 'crm_ds', 'customers', 'TRUNCATE' FROM process WHERE name = 'load_customers_bq'
UNION ALL
SELECT id, 'demo-proj', 'fin_ds', 'invoices', 'APPEND'   FROM process WHERE name = 'load_invoices_bq'
UNION ALL
SELECT id, 'demo-proj', 'sales_ds', 'products', 'TRUNCATE' FROM process WHERE name = 'load_products_bq';

INSERT INTO output_config (process_id, file_format, delimiter, include_header, file_prefix, destination)
SELECT id, 'DELIMITED',   ',', TRUE,  'orders',    'gs://demo-exports/orders/'    FROM process WHERE name = 'export_orders_csv'
UNION ALL
SELECT id, 'DELIMITED',   '|', FALSE, 'orders_p',  'sftp://partner/inbound/'      FROM process WHERE name = 'export_orders_pipe'
UNION ALL
SELECT id, 'FIXED_WIDTH', NULL, FALSE, 'customers','gs://demo-exports/customers/' FROM process WHERE name = 'export_customers_fw'
UNION ALL
SELECT id, 'JSON',        NULL, FALSE, 'invoices', 'gs://demo-exports/invoices/'  FROM process WHERE name = 'export_invoices_json'
UNION ALL
SELECT id, 'XML',         NULL, FALSE, 'products', 'gs://demo-exports/products/'  FROM process WHERE name = 'export_products_xml';

INSERT INTO output_layout_field (process_id, position, column_name, data_type, field_length)
SELECT p.id, v.pos, v.col, v.dtype, v.len
FROM process p
JOIN (VALUES
    (1, 'CUSTOMER_ID', 'NUMBER', 10),
    (2, 'FULL_NAME',   'STRING', 40),
    (3, 'CITY',        'STRING', 25),
    (4, 'CREATED_DT',  'DATE',    8)
) AS v(pos, col, dtype, len) ON TRUE
WHERE p.name = 'export_customers_fw';

INSERT INTO process_link (source_process_id, target_process_id)
SELECT s.id, t.id FROM process s, process t WHERE (s.name, t.name) IN (
    ('load_orders_bq',    'export_orders_csv'),
    ('load_orders_bq',    'export_orders_pipe'),
    ('load_customers_bq', 'export_customers_fw'),
    ('load_invoices_bq',  'export_invoices_json'),
    ('load_products_bq',  'export_products_xml')
);

INSERT INTO process_run (process_id, status, started_at, finished_at, rows_processed)
SELECT id, 'SUCCESS', now() - interval '1 day', now() - interval '1 day' + interval '5 minutes', 120345
FROM process WHERE name IN ('load_orders_bq', 'export_orders_csv')
UNION ALL
SELECT id, 'FAILED', now() - interval '2 hours', now() - interval '2 hours' + interval '1 minute', 0
FROM process WHERE name = 'export_orders_pipe';
