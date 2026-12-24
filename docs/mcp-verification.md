# MCP verification

## Hosted client metadata

- The public [Aistee client document](https://bartek.lol/.well-known/aistee-oauth-client.json) declares a public client, an authorization code grant and the exact loopback callback on port 47836.
- It does not list the refresh grant; issuers can omit refresh tokens.
- The app never falls back to registration or another client automatically.

Run the public check explicitly on a connected build host.

```sh
AISTEE_VERIFY_MCP_CIMD=1 ./gradlew :app:testDebugUnitTest --rerun --tests '*McpHostedCimdTest'
```

- On 2026-12-18, the production metadata inspector and PKCE request builder accepted the public configurations below.
- A test-only transport restricts requests to the client document and specified public issuer endpoints; it can use the build host's HTTPS proxy.
- Android transport, browser, callback and account consent require separate device checks.

| Resource | Requested scope | Initial authorization GET |
| --- | --- | --- |
| https://mcp.linear.app/mcp | `read` | HTTP 200 |
| https://mcp.notion.com/mcp | `default` | HTTP 302 to HTTPS, no OAuth error parameter |
| https://mcp.cloudflare.com/mcp | `user:read` | HTTP 200 |

These are anonymous preflights: the test stops at the first response without following redirects, opening a listener, registering, signing in or exchanging tokens. HTTP 200 can still contain an issuer error page.

The Android instrumentation test `McpHostedSignInTest` uses the real loopback port and Android Keystore with a synthetic browser callback and intercepted token responses; it reopens an isolated encrypted record, checks that only the refresh grant survives, explicitly rotates it and forgets the sign-in. It never contacts an issuer.

Signed-in device check:

1. In Studio → MCP, explicitly select a saved server; inspect the challenge, issuer and requested scopes; choose the hosted client only if advertised.
2. Confirm browser consent and the loopback return. Discover again and approve a harmless test call.
3. Verify that changing the endpoint hides refresh, cancelling never retries the call, and leaving Studio discards the bearer.
4. If the issuer supplies a refresh token: restart, choose the saved server, tap **Refresh sign-in** once; check rotation and **Forget saved sign-in**.
5. Remove the test authorization at the issuer afterwards.
6. Keep credentials, authorization URLs, request bodies and user content out of test reports.

## Scoped OpenAI tool loading

```sh
./gradlew :app:testDebugUnitTest --rerun --tests '*ScopedOpenAiToolsTest'
```

The offline fixture discovers nine synthetic functions, selects the same subset twice and intercepts the serialized OpenAI requests locally. The JUnit report records the UTF-8 bytes and local `o200k_base` count of the `tools` array; it excludes the rest of the request.

| Selected functions | Mode | Bytes | Local tokens |
| ---: | --- | ---: | ---: |
| 2 | Up front | 601 | 132 |
| 2 | On demand | 819 | 189 |
| 8 | Up front | 2401 | 522 |
| 8 | On demand | 2883 | 657 |

- Both modes transfer every selected schema.
- The [hosted search](https://developers.openai.com/api/docs/guides/tools-tool-search) declaration adds a namespace, a summary and search instructions; only the provider can report how much input enters model context or is billed.
- A separate two-request fixture checks token aggregation, successful result delivery and handling of missing usage; its synthetic counts provide no evidence of real savings.

### Device comparison with a metered API key

1. Same supported direct OpenAI model, processing mode, system profile, clean conversation, harmless test prompt and two to eight read-only MCP tools; disable unrelated tools; this route incurs API charges.
2. Select the same functions in the same order; alternate **Load tools on demand** off and on across fresh chats; run multiple pairs, keeping the tool inputs, responses and approval choices consistent. Never approve unexpected calls.
3. Record the displayed mode, completed searches, API request count, reported input and cached tokens, API milliseconds, elapsed milliseconds and successful results shared per requested MCP call; count failed or cancelled sends separately; missing usage stays unknown. Compare medians for matched outcomes and report the number of trials.

- API time sums buffered provider requests; elapsed time also includes local work, MCP calls and user decisions.
- Counts appear on completed replies only; a model can skip search or skip calling tools entirely.
- No paid comparison has been run for this fixture.
