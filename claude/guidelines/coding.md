# Coding guidelines

Owner: the user (review and edit freely). Loaded into the workspace `CLAUDE.md` via `@` import.

## Testing

- Prefer instance methods. Do **not** extract package-private `static` helpers (or widen
  visibility in any other way) just to make code testable.
- When inputs are `@Inject` / picocli fields, test through the public entry point (e.g. a
  command's `run()`): `@ExtendWith(MockitoExtension.class)` + `@InjectMocks` for injected fields,
  `new CommandLine(command).parseArgs(...)` for picocli options.
- If there is truly no alternative to widening visibility, ask first.
