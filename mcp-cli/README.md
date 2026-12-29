# mcp-cli

Small CLI to test and use Streamable HTTP MCP servers without any LLM.

## Build

```bash
./gradlew :mcp-cli:build
```

## Usage

```bash
./gradlew :mcp-cli:run --args='--url http://localhost:8080/mcp tools-list'
./gradlew :mcp-cli:run --args='--url http://localhost:8080/mcp tools-call --name get_last_logged_day'
./gradlew :mcp-cli:run --args='--url http://localhost:8080/mcp raw --method resources/list'
```

## Notes

- Automatically runs `initialize` + `notifications/initialized` before `tools-list` and `tools-call`.
- Supports both JSON and `text/event-stream` responses.
- Add auth headers with `--bearer` or repeated `--header 'Name: Value'` options.

