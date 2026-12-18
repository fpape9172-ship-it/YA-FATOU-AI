package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.data.onGoogleSignInClicked
import com.example.model.PaymentBeneficiary
import com.example.model.PaymentProvider
import com.example.model.SubscriptionCatalog
import com.example.model.SubscriptionPlan
import com.example.model.UserSubscription
import com.example.ui.components.NeonGlowCard
import com.example.ui.theme.LocalYaFatouGlow
import com.example.viewmodel.CheckoutUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PremiumSubscriptionScreen(
    isSignedIn: Boolean,
    isBackendConfigured: Boolean,
    subscription: UserSubscription,
    checkoutState: CheckoutUiState,
    lastPendingTxId: String?,
    onStartCheckout: (SubscriptionPlan, PaymentProvider) -> Unit,
    onBrowserOpened: (String) -> Unit,
    onVerifyPayment: (String?) -> Unit,
    onClearMessage: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val glow = LocalYaFatouGlow.current
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var selectedPlan by remember { mutableStateOf(SubscriptionCatalog.YEARLY) }
    var selectedProvider by remember { mutableStateOf(PaymentProvider.WAVE) }
    var isSigningIn by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    val isActive = subscription.isCurrentlyActive()
    val expiryFormatted = remember(subscription.expiresAtMs) {
        if (subscription.expiresAtMs > 0L) {
            SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE).format(Date(subscription.expiresAtMs))
        } else ""
    }

    LaunchedEffect(checkoutState) {
        if (checkoutState is CheckoutUiState.RedirectReady) {
            val url = checkoutState.session.checkoutUrl
            val txId = checkoutState.session.txId
            val opened = runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (opened) {
                onBrowserOpened(txId)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("premium_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Retour",
                    tint = glow.neonAccent
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Column {
                Text(
                    text = "YA FATOU AI Premium",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Bénéficiaire : ${PaymentBeneficiary.NAME} · Sans code PIN",
                    style = MaterialTheme.typography.bodySmall,
                    color = glow.neonAccent
                )
            }
        }

        // Current Verified Subscription Status
        NeonGlowCard(highlighted = isActive) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isActive) Icons.Default.VerifiedUser else Icons.Default.WorkspacePremium,
                    contentDescription = null,
                    tint = glow.neonAccent,
                    modifier = Modifier.size(30.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isActive) {
                            "Premium actif (vérifié serveur)"
                        } else {
                            "Version Gratuite active"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isActive) glow.neonAccent else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isActive) {
                            "Valable jusqu'au $expiryFormatted · ${subscription.provider ?: "Confirmé"}"
                        } else {
                            "Chat (${SubscriptionCatalog.FREE_DAILY_CHAT_LIMIT}/j), Docs (${SubscriptionCatalog.FREE_DAILY_DOCS_LIMIT}/j), Images (${SubscriptionCatalog.FREE_DAILY_IMAGE_LIMIT}/j) inclus gratuitement."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (!isBackendConfigured) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, glow.cardBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("premium_backend_unconfigured_banner")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Paiements non encore activés sur cette APK : l'URL du serveur sécurisé et les identifiants marchands Wave Business doivent d'abord être configurés. Aucun paiement simulé n'est effectué.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Beneficiary card (FALL BUSINESS) with transparent note on static 3 000 FCFA Wave link
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, glow.cardBorder),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("beneficiary_info_card")
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = "Bénéficiaire officiel : ${PaymentBeneficiary.NAME}",
                    style = MaterialTheme.typography.titleSmall,
                    color = glow.neonAccent,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Réf. marchand Wave : ${PaymentBeneficiary.WAVE_MERCHANT_ID}. Le lien Wave personnel (${PaymentBeneficiary.WAVE_STATIC_LINK_FIXED_AMOUNT_XOF} FCFA fixe) ne permet pas d'ajuster et vérifier automatiquement 2 500 FCFA ou 24 000 FCFA ; l'activation automatique passe uniquement par l'API officielle Wave Business.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Plans Selection
        Text(
            text = "Choisissez votre formule",
            style = MaterialTheme.typography.titleMedium,
            color = glow.neonAccent
        )

        SubscriptionCatalog.PLANS.forEach { plan ->
            val selected = selectedPlan.id == plan.id
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
                border = BorderStroke(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) glow.neonAccent else glow.cardBorder
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        selectedPlan = plan
                        onClearMessage()
                    }
                    .testTag("plan_card_${plan.id}")
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    selectedPlan = plan
                                    onClearMessage()
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = glow.neonAccent)
                            )
                            Column {
                                Text(
                                    text = plan.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                plan.badge?.let { badge ->
                                    Text(
                                        text = badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = glow.neonAccent
                                    )
                                }
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = plan.priceLabel,
                                style = MaterialTheme.typography.titleMedium,
                                color = glow.neonAccent,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = plan.periodLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    plan.highlights.forEach { perk ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 2.dp, horizontal = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = glow.neonAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = perk,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // Official Payment Provider Selection (Zero PIN!)
        Text(
            text = "Moyen de paiement officiel",
            style = MaterialTheme.typography.titleMedium,
            color = glow.neonAccent
        )

        PaymentProvider.entries.forEach { provider ->
            val selected = selectedProvider == provider
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
                border = BorderStroke(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) glow.neonAccent else glow.cardBorder
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable { selectedProvider = provider }
                    .testTag("provider_option_${provider.wireId.lowercase()}")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = { selectedProvider = provider },
                        colors = RadioButtonDefaults.colors(selectedColor = glow.neonAccent)
                    )
                    Icon(
                        imageVector = Icons.Default.AccountBalanceWallet,
                        contentDescription = null,
                        tint = if (selected) glow.neonAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = provider.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = provider.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Zero-PIN Security Notice
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, glow.cardBorder),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("no_pin_security_notice")
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = glow.neonAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Sécurité : YA FATOU AI ne vous demandera jamais votre code PIN Wave. L'abonnement s'active uniquement après confirmation serveur officielle de Wave Business.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Checkout feedback banner
        when (checkoutState) {
            is CheckoutUiState.Error -> {
                StatusCard(text = checkoutState.message, isError = true)
            }
            is CheckoutUiState.Confirmed -> {
                StatusCard(text = checkoutState.message, isError = false)
            }
            is CheckoutUiState.PendingConfirmation -> {
                StatusCard(text = checkoutState.message, isError = false)
            }
            is CheckoutUiState.RedirectReady -> {
                StatusCard(
                    text = "Redirection vers ${checkoutState.session.provider.label}... Appuyez ci-dessous après validation pour vérifier.",
                    isError = false
                )
            }
            else -> Unit
        }

        if (authError != null) {
            StatusCard(text = authError!!, isError = true)
        }

        // Primary CTA: Sign in (if guest) or launch official checkout
        val isBusy = checkoutState is CheckoutUiState.CreatingSession ||
            checkoutState is CheckoutUiState.Verifying

        if (!isSignedIn) {
            Button(
                onClick = {
                    isSigningIn = true
                    authError = null
                    onGoogleSignInClicked(
                        context = context,
                        credentialManager = credentialManager,
                        onAuthSuccess = { isSigningIn = false },
                        onAuthError = { msg ->
                            isSigningIn = false
                            authError = msg
                        },
                        scope = scope,
                        onAuthCancelled = { isSigningIn = false }
                    )
                },
                enabled = !isSigningIn,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("premium_google_sign_in_button")
            ) {
                if (isSigningIn) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Se connecter avec Google pour payer")
                }
            }
        } else {
            Button(
                onClick = { onStartCheckout(selectedPlan, selectedProvider) },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("pay_subscription_button")
            ) {
                if (checkoutState is CheckoutUiState.CreatingSession) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Préparation sécurisée...")
                } else {
                    Text(
                        "Payer ${selectedPlan.priceLabel} avec ${selectedProvider.label}",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (lastPendingTxId != null || checkoutState is CheckoutUiState.PendingConfirmation || isSignedIn) {
                OutlinedButton(
                    onClick = { onVerifyPayment(lastPendingTxId) },
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("verify_payment_button")
                ) {
                    if (checkoutState is CheckoutUiState.Verifying) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Vérifier mon paiement / Actualiser")
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun StatusCard(text: String, isError: Boolean) {
    val glow = LocalYaFatouGlow.current
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (isError) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        },
        border = BorderStroke(
            1.dp,
            if (isError) MaterialTheme.colorScheme.error else glow.neonAccent
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(if (isError) "premium_error_banner" else "premium_status_banner")
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onPrimaryContainer
            },
            modifier = Modifier.padding(12.dp)
        )
    }
}
