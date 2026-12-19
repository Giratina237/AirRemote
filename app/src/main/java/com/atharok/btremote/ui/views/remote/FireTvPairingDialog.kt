package com.atharok.btremote.ui.views.remote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.atharok.btremote.R
import com.atharok.btremote.common.utils.AppIcons
import com.atharok.btremote.domain.entities.firetv.DiscoveredFireTvDevice
import com.atharok.btremote.domain.entities.firetv.FireTvDeviceConfig
import com.atharok.btremote.domain.entities.firetv.FireTvPairingState
import com.atharok.btremote.ui.components.TemplateDialog
import com.atharok.btremote.ui.components.TextLarge
import com.atharok.btremote.ui.components.TextNormal
import com.atharok.btremote.ui.components.TextNormalSecondary
import com.atharok.btremote.ui.components.TextSmall

@Composable
fun FireTvPairingDialog(
    currentConfig: FireTvDeviceConfig?,
    discoveredDevices: List<DiscoveredFireTvDevice>,
    isDiscovering: Boolean,
    pairingState: FireTvPairingState,
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onRequestPin: (host: String) -> Unit,
    onVerifyPin: (host: String, pin: String) -> Unit,
    onUnpair: () -> Unit,
    onResetPairingState: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    var host by remember(currentConfig?.host) { mutableStateOf(currentConfig?.host.orEmpty()) }
    var pin by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onStartDiscovery()
        onDispose {
            onStopDiscovery()
            onResetPairingState()
        }
    }

    LaunchedEffect(pairingState) {
        if (pairingState is FireTvPairingState.Paired) {
            onDismissRequest()
        }
    }

    val isBusy = pairingState is FireTvPairingState.RequestingPin ||
        pairingState is FireTvPairingState.VerifyingPin

    TemplateDialog(
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.padding_normal))
            ) {
                Icon(imageVector = AppIcons.Wifi, contentDescription = null)
                TextLarge(text = stringResource(R.string.fire_tv_wifi_setup))
            }
        },
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.padding_medium))
            ) {
                TextNormalSecondary(text = stringResource(R.string.fire_tv_wifi_description))

                if (currentConfig?.isPaired == true) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(dimensionResource(R.dimen.padding_normal)),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            TextNormal(
                                text = stringResource(R.string.fire_tv_paired_status, currentConfig.host),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(onClick = onUnpair, enabled = !isBusy) {
                                TextSmall(text = stringResource(R.string.fire_tv_unpair))
                            }
                        }
                    }
                }

                if (isDiscovering && discoveredDevices.isEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.padding_normal))
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        TextSmall(text = stringResource(R.string.fire_tv_discovering))
                    }
                } else if (discoveredDevices.isEmpty()) {
                    TextSmall(text = stringResource(R.string.fire_tv_no_devices_found))
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.padding_small))) {
                        discoveredDevices.forEach { device ->
                            Surface(
                                color = if (host == device.host) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isBusy) { host = device.host }
                            ) {
                                Column(
                                    modifier = Modifier.padding(dimensionResource(R.dimen.padding_normal))
                                ) {
                                    TextNormal(text = device.name)
                                    TextSmall(text = device.host)
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { TextNormal(text = stringResource(R.string.fire_tv_ip_address)) },
                    placeholder = { TextSmall(text = stringResource(R.string.fire_tv_ip_hint)) },
                    singleLine = true,
                    enabled = !isBusy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = { onRequestPin(host) },
                    enabled = host.isNotBlank() && !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (pairingState is FireTvPairingState.RequestingPin) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        TextNormal(text = stringResource(R.string.fire_tv_send_pin))
                    }
                }

                if (pairingState is FireTvPairingState.WaitingForPin ||
                    pairingState is FireTvPairingState.VerifyingPin
                ) {
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { input ->
                            pin = input.filter { it.isDigit() }.take(6)
                        },
                        label = { TextNormal(text = stringResource(R.string.fire_tv_pin_label)) },
                        singleLine = true,
                        enabled = !isBusy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = { onVerifyPin(host, pin) },
                        enabled = pin.isNotBlank() && !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (pairingState is FireTvPairingState.VerifyingPin) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            TextNormal(text = stringResource(R.string.fire_tv_verify_pin))
                        }
                    }
                }

                if (pairingState is FireTvPairingState.Error) {
                    TextNormal(
                        text = pairingState.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        modifier = modifier,
        dismissButtonText = stringResource(R.string.close),
        onDismissRequest = onDismissRequest
    )
}
