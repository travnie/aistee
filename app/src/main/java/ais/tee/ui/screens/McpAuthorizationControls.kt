package ais.tee.ui.screens

import ais.tee.data.engine.McpAuthorizationChallenge
import ais.tee.data.engine.McpAuthorizationFailure
import ais.tee.data.engine.McpAuthorizationInspection
import ais.tee.data.engine.McpAuthorizationInspector
import ais.tee.data.engine.McpDiscoveryOutcome
import ais.tee.data.engine.McpOAuthGrant
import ais.tee.data.engine.McpOAuthResult
import ais.tee.data.engine.McpOAuthSignIn
import ais.tee.data.engine.MCP_HOSTED_CLIENT_ID
import ais.tee.data.engine.validatedMcpEndpoint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
internal fun McpAuthorizationControls(
    state: McpPreviewState,
    challenge: McpAuthorizationChallenge,
    scope: CoroutineScope,
    inspector: McpAuthorizationInspector,
    signIn: McpOAuthSignIn,
    onGrantConnected: (McpOAuthGrant) -> Unit = {},
) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().testTag("mcp_authorization"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Sign-in required", style = MaterialTheme.typography.titleMedium)
        Text("This server requires authorization. Check its public sign-in details before connecting.",
            style = MaterialTheme.typography.bodySmall)
        Text("Resource metadata: " + (challenge.resourceMetadata?.take(2_048)
            ?: "Well-known location at ${challenge.endpoint}"), style = MaterialTheme.typography.bodySmall)
        Text("This check contacts that address. Each issuer is contacted only when you select it below. " +
            "These details are supplied by the server and do not establish trust.", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = {
            state.resourceInspection = null
            state.authorizationInspection = null
            state.oauthClientId = ""
            state.oauthNotice = null
            state.inspectAuthorization(challenge, scope, { inspector.inspectResource(challenge) }) {
                state.resourceInspection = it
            }
        }, enabled = !state.busy, modifier = Modifier.testTag("mcp_inspect_resource")) {
            Text("Check sign-in details")
        }
        when (val resourceResult = state.resourceInspection) {
            is McpAuthorizationInspection.Found -> {
                val resource = resourceResult.metadata
                Text("Resource: ${resource.resource}", style = MaterialTheme.typography.bodySmall)
                Text("Requested permissions: " + resource.scopes.joinToString(" ").ifEmpty { "Not specified" },
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("mcp_oauth_scopes"))
                resource.authorizationServers.forEachIndexed { index, issuer ->
                    Text(issuer, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = {
                        state.authorizationInspection = null
                        state.oauthClientId = ""
                        state.oauthNotice = null
                        state.inspectAuthorization(challenge, scope, { inspector.inspectServer(resource, issuer) }) {
                            state.authorizationInspection = it
                        }
                    }, enabled = !state.busy, modifier = Modifier.testTag("mcp_inspect_issuer_$index")) {
                        Text("Inspect issuer ${index + 1}")
                    }
                }
            }
            is McpAuthorizationInspection.Failed -> InspectionError(resourceResult.reason)
            null -> Unit
        }
        when (val serverResult = state.authorizationInspection) {
            is McpAuthorizationInspection.Found -> {
                val server = serverResult.metadata
                Column(Modifier.testTag("mcp_oauth_server"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Issuer: ${server.issuer}", style = MaterialTheme.typography.bodySmall)
                    Text("Authorization: ${server.authorizationEndpoint}", style = MaterialTheme.typography.bodySmall)
                    Text("Token endpoint: ${server.tokenEndpoint}", style = MaterialTheme.typography.bodySmall)
                    Text("PKCE S256: ${if (server.supportsS256) "Advertised" else "Not advertised"}",
                        style = MaterialTheme.typography.bodySmall)
                    if (!server.supportsS256) {
                        Text("This issuer does not advertise PKCE S256. Aistee cannot safely start a native OAuth authorization with these details.",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("mcp_oauth_pkce_warning"))
                    }
                    Text("Client metadata registration: ${if (server.supportsClientMetadata) "Advertised" else "Not advertised"}",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Legacy dynamic registration: ${if (server.hasRegistrationEndpoint) "Advertised" else "Not advertised"}",
                        style = MaterialTheme.typography.bodySmall)
                    if (!server.authorizationResponseIssuerRequired) {
                        Text("This issuer does not advertise RFC 9207 response issuer binding. Browser sign-in is unavailable.",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("mcp_oauth_issuer_warning"))
                    }
                    if (server.supportsS256 && server.authorizationResponseIssuerRequired &&
                        state.resourceInspection is McpAuthorizationInspection.Found) {
                        Text("Use a pre-registered public OAuth client. Its registration must allow a dynamic loopback port " +
                            "at http://127.0.0.1:<port>/mcp/oauth/callback.",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(value = state.oauthClientId,
                            onValueChange = { state.oauthClientId = it.take(2_048) },
                            label = { Text("Public OAuth client ID (not a secret)") },
                            singleLine = true, enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth().testTag("mcp_oauth_client_id"))
                        Text("Review the issuer and scopes above. Sign-in opens your browser. No password or cookies are copied. " +
                            if (state.savedServers.selected(state) != null)
                                "The access token stays in memory. An optional refresh token is saved encrypted on this device for manual refresh."
                            else "This session stays in memory. No refresh token is saved.",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = {
                            state.startMcpOAuth(challenge, scope, signIn, onGrantConnected = onGrantConnected) { url -> launchAuthorization(context, url) }
                        }, enabled = !state.busy && state.oauthClientId.isNotBlank() &&
                            state.oauthClientId.none { it.isWhitespace() || it.isISOControl() },
                            modifier = Modifier.testTag("mcp_oauth_sign_in")) { Text("Sign in with browser") }
                        if (server.supportsClientMetadata) {
                            Text("Aistee public client: $MCP_HOSTED_CLIENT_ID. Uses a registered loopback redirect; no remote registration or client secret.",
                                style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = {
                                state.startMcpOAuth(challenge, scope, signIn, onGrantConnected = onGrantConnected, hostedMetadata = true) { url ->
                                    launchAuthorization(context, url)
                                }
                            }, enabled = !state.busy && state.oauthClientId.isBlank(),
                                modifier = Modifier.testTag("mcp_oauth_hosted_sign_in")) {
                                Text("Sign in as Aistee (CIMD)")
                            }
                        }
                        if (server.hasRegistrationEndpoint && server.registrationEndpoint != null) {
                            Text("Legacy dynamic registration: ${server.registrationEndpoint}",
                                style = MaterialTheme.typography.bodySmall)
                            Text("Use only if you do not have a registered client. Creates a public client at the issuer " +
                                "and then opens the browser. Cancellation or failure may leave that remote client registered. " +
                                "Only the public client ID is kept in this sign-in form for retry; no registration credentials are saved.",
                                style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = {
                                state.startMcpOAuth(challenge, scope, signIn, onGrantConnected = onGrantConnected, dynamicRegistration = true) { url ->
                                    launchAuthorization(context, url)
                                }
                            }, enabled = !state.busy && state.oauthClientId.isBlank(),
                                modifier = Modifier.testTag("mcp_oauth_register_sign_in")) {
                                Text("Register public client and sign in")
                            }
                        }
                    }
                }
            }
            is McpAuthorizationInspection.Failed -> InspectionError(serverResult.reason)
            null -> Unit
        }
        if (state.busy && !state.savedServers.refreshing) {
            Text(when {
                state.registeringClient -> "Registering public client…"
                state.signingIn -> "Waiting for browser sign-in…"
                else -> "Checking sign-in details…"
            },
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = state::cancelPending, modifier = Modifier.testTag("mcp_stop_auth_inspection")) {
                Text(if (state.signingIn) "Cancel sign-in" else "Stop checking")
            }
        }
        state.oauthNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("mcp_oauth_notice")) }
        Text("No tool call is automatically retried after authorization.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun InspectionError(reason: McpAuthorizationFailure) {
    Text(when (reason) {
        McpAuthorizationFailure.INVALID_METADATA -> "The sign-in details are missing, incompatible or do not match this server."
        McpAuthorizationFailure.NETWORK_FAILURE -> "Cannot reach the metadata address. Check the network and try again."
        McpAuthorizationFailure.TIMEOUT -> "Checking sign-in details timed out."
    }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag("mcp_oauth_error"))
}

/** One explicit check at a time; edits, server switches and disposal invalidate late responses. */
internal fun <T : Any> McpPreviewState.inspectAuthorization(
    challenge: McpAuthorizationChallenge,
    scope: CoroutineScope,
    check: suspend () -> McpAuthorizationInspection<T>,
    accept: (McpAuthorizationInspection<T>) -> Unit,
) {
    fun current() = (outcome as? McpDiscoveryOutcome.AuthorizationRequired)?.challenge === challenge &&
        validatedMcpEndpoint(endpoint) == validatedMcpEndpoint(challenge.endpoint)
    if (busy || !current()) return
    busy = true
    val requestEpoch = ++epoch
    job = scope.launch {
        try {
            val result = check()
            if (epoch == requestEpoch && current()) accept(result)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { // skipcq: KT-W1064
            // Injectable callbacks can throw; do not expose remote exception messages.
            if (epoch == requestEpoch && current()) accept(
                McpAuthorizationInspection.Failed(McpAuthorizationFailure.INVALID_METADATA)
            )
        } finally {
            if (epoch == requestEpoch) {
                busy = false
                job = null
            }
        }
    }
}

/** Explicit browser action; the exact challenge and inspected metadata must still be current. */
internal fun McpPreviewState.startMcpOAuth(
    challenge: McpAuthorizationChallenge,
    scope: CoroutineScope,
    signIn: McpOAuthSignIn,
    dynamicRegistration: Boolean = false,
    hostedMetadata: Boolean = false,
    onGrantConnected: (McpOAuthGrant) -> Unit = {},
    launchBrowser: (String) -> Boolean,
) {
    val resource = (resourceInspection as? McpAuthorizationInspection.Found)?.metadata ?: return
    val server = (authorizationInspection as? McpAuthorizationInspection.Found)?.metadata ?: return
    val clientId = oauthClientId
    var expectedClientId = clientId
    if (hostedMetadata && (dynamicRegistration || clientId.isNotBlank() || !server.supportsClientMetadata)) return
    if (dynamicRegistration && (clientId.isNotBlank() || !server.hasRegistrationEndpoint ||
            server.registrationEndpoint == null)) return
    val target = validatedMcpEndpoint(endpoint.trim()) ?: return
    fun current() = (outcome as? McpDiscoveryOutcome.AuthorizationRequired)?.challenge === challenge &&
        validatedMcpEndpoint(endpoint.trim()) == target && validatedMcpEndpoint(challenge.endpoint) == target &&
        (resourceInspection as? McpAuthorizationInspection.Found)?.metadata === resource &&
        (authorizationInspection as? McpAuthorizationInspection.Found)?.metadata === server &&
        oauthClientId == expectedClientId
    if (busy || !current()) return
    busy = true
    signingIn = true
    registeringClient = dynamicRegistration
    oauthNotice = null
    val requestEpoch = ++epoch
    job = scope.launch {
        var attempt: McpOAuthSignIn.Attempt? = null
        try {
            withContext(Dispatchers.IO) {
                attempt = when {
                    hostedMetadata -> signIn.startHosted(target.toString(), resource, server)
                    dynamicRegistration -> signIn.startRegistered(target.toString(), resource, server)
                    else -> signIn.start(target.toString(), resource, server, clientId)
                }
            }
            if (epoch != requestEpoch || !current()) return@launch
            registeringClient = false
            val opened = attempt
            if (opened == null) {
                oauthNotice = if (dynamicRegistration)
                    "Registration failed or was rejected. A remote client may already exist. Use a registered public client ID or check the issuer."
                else "Unsupported OAuth client or sign-in metadata."
                return@launch
            }
            opened.registeredClientId?.let { id ->
                // RFC 8252 loopback registration permits a new port on retry. Keep only public ID.
                expectedClientId = id
                oauthClientId = id
            }
            oauthAttempt = opened
            if (!launchBrowser(opened.authorizationUrl)) {
                oauthNotice = "No browser available for sign-in."
                return@launch
            }
            val result = opened.finish()
            if (epoch != requestEpoch || !current()) {
                (result as? McpOAuthResult.Connected)?.grant?.discard()
                return@launch
            }
            when (result) {
                is McpOAuthResult.Connected -> {
                    oauthGrant?.discard()
                    oauthGrant = result.grant
                    // Persist only the optional refresh grant for an explicitly saved server;
                    // the access token itself stays volatile in memory.
                    onGrantConnected(result.grant)
                    lastOAuthChallenge = challenge.copy(scopes = resource.scopes, insufficientScope = false)
                    outcome = null
                    resourceInspection = null
                    authorizationInspection = null
                    oauthClientId = ""
                    oauthNotice = "Connected. Discover tools to use this session."
                }
                McpOAuthResult.Denied -> oauthNotice = "Sign-in denied by the user."
                McpOAuthResult.Failed -> oauthNotice = "Sign-in failed. Check the public client registration and issuer."
                McpOAuthResult.TimedOut -> oauthNotice = "Sign-in timed out."
                McpOAuthResult.InvalidGrant -> oauthNotice = "Sign-in rejected by the server; sign in again."
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { // skipcq: KT-W1064
            if (epoch == requestEpoch && current()) oauthNotice = if (dynamicRegistration)
                "Could not complete sign-in. A remote client may already exist."
            else if (hostedMetadata) "Could not complete Aistee sign-in. The loopback port may be busy; check the issuer or try again."
            else "Could not complete browser sign-in."
        } finally {
            attempt?.close()
            if (epoch == requestEpoch) {
                oauthAttempt = null
                signingIn = false
                registeringClient = false
                busy = false
                job = null
            }
        }
    }
}
