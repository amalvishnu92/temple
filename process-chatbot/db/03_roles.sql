-- Read-only role used by the chatbot backend. It can read the view and the
-- tables the view depends on, and nothing else. Change the password before use.
CREATE ROLE chatbot_ro LOGIN PASSWORD 'change-me';
GRANT CONNECT ON DATABASE processdb TO chatbot_ro;
GRANT USAGE ON SCHEMA public TO chatbot_ro;
GRANT SELECT ON v_process_summary, process, process_link, output_layout_field TO chatbot_ro;
