package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.core.*
import at.sw.bettercalendarm365.data.Account
import at.sw.bettercalendarm365.data.AccountState

@Composable
internal fun Page(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (!LocalPageInAppBar.current) Text(title, style = MaterialTheme.typography.headlineLarge)
        content()
    }
}

internal enum class Action { SIGN_IN, SIGN_OUT, REMOVE, CALENDARS, REFRESH }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccountList(accounts: List<Account>, busy: Boolean, add: () -> Unit, action: (Action, Account) -> Unit) {
    var confirmKey by rememberSaveable { mutableStateOf<String?>(null) }
    val confirm = accounts.find { it.key == confirmKey }
    if (confirm != null) {
        AlertDialog(onDismissRequest = { confirmKey = null },
            title = { Text(stringResource(R.string.remove_title, confirm.label)) },
            text = { Text(stringResource(R.string.remove_message)) },
            confirmButton = { TextButton(onClick = { confirmKey = null; action(Action.REMOVE, confirm) }) {
                Text(stringResource(R.string.remove))
            } },
            dismissButton = { TextButton(onClick = { confirmKey = null }) { Text(stringResource(R.string.cancel)) } })
    }
    Page(stringResource(R.string.accounts)) {
        Button(onClick = add, enabled = !busy) { Text(stringResource(R.string.add_account)) }
        if (accounts.isEmpty()) Text(stringResource(R.string.no_accounts))
        accounts.forEach { account ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(account.label, style = MaterialTheme.typography.titleLarge)
                    Text(account.upn ?: account.tenant, style = MaterialTheme.typography.bodyMedium)
                    val status = when (account.state) {
                        AccountState.SIGNED_IN -> R.string.signed_in
                        AccountState.SIGN_IN_NEEDED -> R.string.sign_in_needed
                        AccountState.ERROR -> R.string.state_error
                    }
                    Text(stringResource(status), color = if (account.state == AccountState.ERROR)
                        MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    account.lastError?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    FlowRow {
                        if (account.state != AccountState.SIGNED_IN) {
                            TextButton(onClick = { action(Action.SIGN_IN, account) }, enabled = !busy) {
                                Text(stringResource(R.string.sign_in))
                            }
                        }
                        if (account.msalId != null) {
                            TextButton(onClick = { action(Action.CALENDARS, account) }) { Text(stringResource(R.string.calendars)) }
                            TextButton(onClick = { action(Action.REFRESH, account) }, enabled = !busy) { Text(stringResource(R.string.refresh)) }
                            TextButton(onClick = { action(Action.SIGN_OUT, account) }, enabled = !busy) { Text(stringResource(R.string.sign_out)) }
                        }
                        TextButton(onClick = { confirmKey = account.key }, enabled = !busy) { Text(stringResource(R.string.remove)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AddAccount(save: (AccountInput) -> Unit) {
    var label by rememberSaveable { mutableStateOf("") }
    var client by rememberSaveable { mutableStateOf("") }
    var tenant by rememberSaveable { mutableStateOf("") }
    val input = AccountInput(label, client, tenant)
    Page(stringResource(R.string.add_account)) {
        OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(R.string.label)) })
        OutlinedTextField(client, { client = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(R.string.client_id)) }, isError = client.isNotEmpty() && !validClientId(client),
            supportingText = { Text(stringResource(R.string.client_help)) })
        OutlinedTextField(tenant, { tenant = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(R.string.tenant)) }, isError = tenant.isNotEmpty() && !validTenant(tenant),
            supportingText = { Text(stringResource(R.string.tenant_help)) })
        Button(onClick = { save(input) }, enabled = input.valid) { Text(stringResource(R.string.save)) }
    }
}
