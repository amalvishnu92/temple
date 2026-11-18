# Process Chatbot

Chat UI where users ask natural-language questions about INPUT/OUTPUT process configurations.
The LLM (Claude, via tool use) never writes SQL. It calls three fixed, parameterised query tools.

```
Angular chat UI ──POST /api/chat──► Spring Boot ──tool-use loop──► Claude API
                                        │  tool calls (fixed SQL, bound params)
                                        ▼
                              Postgres (read-only role, view + tables)
```

## Layout

| Path | What it is |
|---|---|
| `db/01_schema.sql` | Sample tables and the `v_process_summary` view the bot queries |
| `db/02_seed.sql` | Fictional sample processes, links, layouts and runs |
| `db/03_roles.sql` | `chatbot_ro` role: SELECT only, no write access |
| `backend/` | Spring Boot 3.5 / Java 21 API, tool-use loop, tests |
| `frontend/` | Angular chat UI (standalone components, signals) |

## 1. Start the database

```bash
docker compose up -d
```

The scripts in `db/` run automatically on first start. To use an existing Postgres instead, run the three files in order with `psql`.

## 2. Start the backend

```bash
export ANTHROPIC_API_KEY=sk-ant-...        # required
cd backend
mvn spring-boot:run
```

Optional overrides: `LLM_MODEL`, `DB_URL`, `DB_USER`, `DB_PASSWORD`. Change the `chatbot_ro` password in `db/03_roles.sql` before using this beyond local development.

Run the tests (they need the database from step 1; the Claude API is mocked):

```bash
cd backend && mvn test
```

## 3. Start the frontend

```bash
cd frontend
npm install
npm start          # http://localhost:4200, /api is proxied to :8080
```

## Example questions

- List all OUTPUT processes with a delimited file format
- Which processes feed export_orders_csv?
- Show the configuration of export_customers_fw
- Which INPUT processes are inactive?

## How it works

- **Tools** (`backend/.../tools/ProcessTools.java`): `search_processes`, `get_process_lineage`, `get_process_details`. Enum values are checked against an allow-list, and values are bound as named parameters.
- **Loop** (`backend/.../chat/ChatService.java`): up to 5 rounds of model → tool → model. Tool errors go back to the model as generic messages; details are logged server-side.
- **Response**: the model writes a short summary. Table rows come straight from the database, so they can't be hallucinated.
- **Model**: `claude-sonnet-5-5` by default, set with `LLM_MODEL`.

## Before production

- **Authentication**: the API has no login yet. Add Spring Security with your SSO (OIDC/SAML) and filter the query by the user's team.
- **Secrets**: keep `ANTHROPIC_API_KEY` and DB credentials in a secret manager, not in the shell or config files.
- **Accuracy**: build a question set with expected answers (for example 30–50 real questions) and re-run it after changing prompts or tools.
- **Your schema**: replace `db/01_schema.sql` with your real tables and adjust `v_process_summary` and the tool SQL to match. Keep the view as the only thing the chatbot can read.
- **Observability and cost**: log tool calls and token usage per request, and add rate limits per user.
