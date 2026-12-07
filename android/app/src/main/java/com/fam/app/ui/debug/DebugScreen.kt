package com.fam.app.ui.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fam.app.BuildConfig
import com.fam.app.R
import com.fam.app.ui.theme.FamTheme

@Composable
fun DebugScreen(vm: DebugViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    DebugContent(state, vm::onEndpointChange, vm::testConnection)
}

@Composable
fun DebugContent(state: DebugState, onEndpointChange: (String) -> Unit, onTest: () -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.debug_title), style = MaterialTheme.typography.headlineSmall)

            OutlinedTextField(
                value = state.endpoint,
                onValueChange = onEndpointChange,
                label = { Text(stringResource(R.string.debug_endpoint_label)) },
                supportingText = { Text(stringResource(R.string.debug_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = onTest,
                enabled = !state.loading && state.endpoint.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.loading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.debug_test_connection))
                }
            }

            when (val r = state.result) {
                null -> Unit
                is HealthResult.Ok -> Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.debug_ok, r.apiVersion, r.appMinVersion, r.ms),
                        modifier = Modifier.padding(16.dp),
                    )
                }
                is HealthResult.Error -> Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Text(
                        stringResource(R.string.debug_error, r.code, r.message, r.ms),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }

            Text(
                stringResource(R.string.debug_build, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Preview
@Composable
private fun DebugPreview() {
    FamTheme {
        DebugContent(
            DebugState(endpoint = "https://script.google.com/macros/s/…/exec", result = HealthResult.Ok(1, 1, 840)),
            onEndpointChange = {},
            onTest = {},
        )
    }
}
