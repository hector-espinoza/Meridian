package com.meridian.finance.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.meridian.finance.ui.theme.LocalMeridianColors

/**
 * Dialog for creating a new 6-digit Vault PIN (with confirmation) when enabling SQLCipher encryption.
 */
@Composable
fun CreateVaultPinDialog(
    onDismiss: () -> Unit,
    onConfirmPin: (CharArray) -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    MeridianAlertDialog(
        onDismissRequest = onDismiss,
        title = "Enable Vault Encryption",
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Set a 6-digit PIN to wrap your 256-bit SQLCipher database key via PBKDF2WithHmacSHA256 (210,000 rounds). Your PIN is never stored — if forgotten, encrypted data cannot be recovered.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                MeridianTextField(
                    value = pin,
                    onValueChange = { raw ->
                        pin = raw.filter { it.isDigit() }.take(6)
                        error = null
                    },
                    label = "6-digit PIN",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )

                MeridianTextField(
                    value = confirmPin,
                    onValueChange = { raw ->
                        confirmPin = raw.filter { it.isDigit() }.take(6)
                        error = null
                    },
                    label = "Confirm 6-digit PIN",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )

                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            MeridianPrimaryButton(
                onClick = {
                    when {
                        pin.length != 6 -> error = "PIN must be exactly 6 digits"
                        pin != confirmPin -> error = "PINs do not match"
                        else -> onConfirmPin(pin.toCharArray())
                    }
                },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text("Encrypt Vault")
            }
        },
        dismissButton = {
            MeridianOutlinedButton(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}

/**
 * AuthZ dialog requiring the current 6-digit PIN before high-impact security changes
 * (disabling encryption or resetting encrypted holdings).
 */
@Composable
fun AuthZPinVerifyDialog(
    title: String,
    description: String,
    confirmLabel: String,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onVerifyPin: (CharArray) -> Unit
) {
    var pin by remember { mutableStateOf("") }

    MeridianAlertDialog(
        onDismissRequest = onDismiss,
        title = title,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                MeridianTextField(
                    value = pin,
                    onValueChange = { raw -> pin = raw.filter { it.isDigit() }.take(6) },
                    label = "Current 6-digit PIN",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                errorMessage?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            MeridianPrimaryButton(
                enabled = pin.length == 6,
                onClick = { onVerifyPin(pin.toCharArray()) },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            MeridianOutlinedButton(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}

/**
 * Re-wraps the existing 256-bit DEK under a new 6-digit PIN (envelope key rotation).
 */
@Composable
fun ChangeVaultPinDialog(
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSubmitChange: (currentPin: CharArray, newPin: CharArray) -> Unit
) {
    var currentPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    MeridianAlertDialog(
        onDismissRequest = onDismiss,
        title = "Change Vault PIN",
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Re-wraps your existing database key with a fresh PBKDF2 salt — no database re-encryption required.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                MeridianTextField(
                    value = currentPin,
                    onValueChange = { currentPin = it.filter { c -> c.isDigit() }.take(6); localError = null },
                    label = "Current PIN",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                MeridianTextField(
                    value = newPin,
                    onValueChange = { newPin = it.filter { c -> c.isDigit() }.take(6); localError = null },
                    label = "New 6-digit PIN",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                MeridianTextField(
                    value = confirmPin,
                    onValueChange = { confirmPin = it.filter { c -> c.isDigit() }.take(6); localError = null },
                    label = "Confirm New PIN",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                val shownError = localError ?: errorMessage
                shownError?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            MeridianPrimaryButton(
                onClick = {
                    when {
                        currentPin.length != 6 -> localError = "Enter your current 6-digit PIN"
                        newPin.length != 6 -> localError = "New PIN must be 6 digits"
                        newPin != confirmPin -> localError = "New PINs do not match"
                        else -> onSubmitChange(currentPin.toCharArray(), newPin.toCharArray())
                    }
                },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text("Update PIN")
            }
        },
        dismissButton = {
            MeridianOutlinedButton(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}

/**
 * Prompts for a passphrase (min 8 chars + confirmation) to encrypt a portable `.meridian` backup.
 */
@Composable
fun ExportBackupPassphraseDialog(
    onDismiss: () -> Unit,
    onConfirmPassphrase: (CharArray) -> Unit
) {
    var passphrase by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    MeridianAlertDialog(
        onDismissRequest = onDismiss,
        title = "Export Encrypted Backup",
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Creates an AES-256-GCM encrypted .meridian file (PBKDF2 210k rounds) with your holdings, vesting grants, 401(k), real estate, and projection rules so you can migrate phones or reinstall cleanly.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                MeridianTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it; error = null },
                    label = "Backup Passphrase (8+ chars)",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                MeridianTextField(
                    value = confirm,
                    onValueChange = { confirm = it; error = null },
                    label = "Confirm Passphrase",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            MeridianPrimaryButton(
                onClick = {
                    when {
                        passphrase.length < 8 -> error = "Passphrase must be at least 8 characters"
                        passphrase != confirm -> error = "Passphrases do not match"
                        else -> onConfirmPassphrase(passphrase.toCharArray())
                    }
                },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text("Export")
            }
        },
        dismissButton = {
            MeridianOutlinedButton(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}

/**
 * Prompts for the backup passphrase and restore mode (Replace All vs Merge) when importing a `.meridian` file.
 */
@Composable
fun ImportBackupPassphraseDialog(
    errorMessage: String?,
    onDismiss: () -> Unit,
    onConfirmImport: (passphrase: CharArray, replaceExisting: Boolean) -> Unit
) {
    val extended = LocalMeridianColors.current
    var passphrase by remember { mutableStateOf("") }
    var replaceExisting by remember { mutableStateOf(true) }

    MeridianAlertDialog(
        onDismissRequest = onDismiss,
        title = "Restore Encrypted Backup",
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter the passphrase used when exporting this .meridian backup file.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                MeridianTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = "Backup Passphrase",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Restore Mode",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(true to "Replace All", false to "Merge").forEach { (isReplace, label) ->
                        val selected = replaceExisting == isReplace
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { replaceExisting = isReplace },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                extended.subtleSurface
                            },
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else extended.cardBorder
                            )
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    }
                }
                errorMessage?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            MeridianPrimaryButton(
                enabled = passphrase.isNotEmpty(),
                onClick = { onConfirmImport(passphrase.toCharArray(), replaceExisting) },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(if (replaceExisting) "Replace" else "Merge")
            }
        },
        dismissButton = {
            MeridianOutlinedButton(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}
