package com.meridian.finance.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian.finance.security.EnvelopeCryptoEngine
import com.meridian.finance.security.VaultSessionState
import com.meridian.finance.ui.theme.LocalMeridianColors
import kotlinx.coroutines.delay

@Composable
fun VaultLockScreen(
    vaultState: VaultSessionState,
    onSubmitPin: (CharArray) -> Unit,
    onRequestBiometricUnlock: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extended = LocalMeridianColors.current
    // Store typed digits in a mutable CharArray (never an immutable String) and zeroize on submit/dispose
    val pinBuffer = remember { CharArray(6) }
    var pinLength by remember { mutableIntStateOf(0) }
    var autoPrompted by remember { mutableStateOf(false) }

    fun clearPinBuffer() {
        EnvelopeCryptoEngine.zeroize(pinBuffer)
        pinLength = 0
    }

    fun appendDigit(digit: Char) {
        if (pinLength < 6) {
            pinBuffer[pinLength] = digit
            val nextLen = pinLength + 1
            pinLength = nextLen
            if (nextLen == 6) {
                val submission = pinBuffer.copyOf()
                clearPinBuffer()
                onSubmitPin(submission)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { EnvelopeCryptoEngine.zeroize(pinBuffer) }
    }

    val canUseBiometric = vaultState.config.biometricEnabled &&
        !vaultState.config.biometricInvalidated &&
        vaultState.biometricAvailable

    LaunchedEffect(canUseBiometric, vaultState.isLocked) {
        if (vaultState.isLocked && canUseBiometric && !autoPrompted) {
            autoPrompted = true
            delay(180L)
            onRequestBiometricUnlock()
        }
    }

    LaunchedEffect(vaultState.errorMessage) {
        if (vaultState.errorMessage != null) {
            clearPinBuffer()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Top Brand & Vault Status
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(top = 24.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = "Encrypted vault locked",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Meridian Vault",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = if (vaultState.config.biometricInvalidated) {
                    "Device fingerprints changed — unlock with your 6-digit PIN"
                } else {
                    "Enter your 6-digit PIN or scan fingerprint"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(28.dp))

            // 6-digit PIN dot indicator
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(6) { index ->
                    val filled = index < pinLength
                    val dotColor by animateColorAsState(
                        targetValue = if (filled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        animationSpec = tween(140),
                        label = "pin_dot_$index"
                    )
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Box(
                modifier = Modifier.height(24.dp),
                contentAlignment = Alignment.Center
            ) {
                when {
                    vaultState.isBusy -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    vaultState.errorMessage != null -> {
                        Text(
                            text = vaultState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = extended.negative,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        // Sleek Numeric Keypad
        Column(
            modifier = Modifier.widthIn(max = 320.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val rows = listOf(
                listOf('1', '2', '3'),
                listOf('4', '5', '6'),
                listOf('7', '8', '9')
            )
            rows.forEach { digits ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    digits.forEach { digit ->
                        KeypadDigitButton(
                            label = digit.toString(),
                            enabled = !vaultState.isBusy,
                            onClick = { appendDigit(digit) }
                        )
                    }
                }
            }

            // Bottom row: Biometric | 0 | Backspace
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(70.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canUseBiometric && !vaultState.isBusy) {
                            onRequestBiometricUnlock()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (canUseBiometric) {
                        Icon(
                            imageVector = Icons.Outlined.Fingerprint,
                            contentDescription = "Unlock with fingerprint",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                KeypadDigitButton(
                    label = "0",
                    enabled = !vaultState.isBusy,
                    onClick = { appendDigit('0') }
                )

                Box(
                    modifier = Modifier
                        .size(70.dp)
                        .clip(CircleShape)
                        .clickable(enabled = pinLength > 0 && !vaultState.isBusy) {
                            if (pinLength > 0) {
                                pinLength -= 1
                                pinBuffer[pinLength] = '\u0000'
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Backspace,
                        contentDescription = "Delete digit",
                        tint = if (pinLength > 0) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        },
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        // Bottom Crypto Spec Badge
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, extended.cardBorder)
        ) {
            Text(
                text = "SQLCipher AES-256 · Hardware-Peppered PBKDF2",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
private fun KeypadDigitButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val extended = LocalMeridianColors.current
    Surface(
        modifier = Modifier
            .size(70.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extended.cardBorder)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontSize = 24.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
