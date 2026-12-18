package com.example.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.DailyQuotaSnapshot
import com.example.core.FreeQuotaStore
import com.example.core.QuotaFeature
import com.example.data.PaymentGateway
import com.example.model.PaymentCheckoutSession
import com.example.model.PaymentProvider
import com.example.model.SubscriptionCatalog
import com.example.model.SubscriptionPlan
import com.example.model.SubscriptionStatus
import com.example.model.UserSubscription
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface CheckoutUiState {
    data object Idle : CheckoutUiState
    data object CreatingSession : CheckoutUiState
    data class RedirectReady(val session: PaymentCheckoutSession) : CheckoutUiState
    data class Verifying(val txId: String) : CheckoutUiState
    data class Confirmed(val txId: String, val message: String) : CheckoutUiState
    data class PendingConfirmation(val txId: String, val message: String) : CheckoutUiState
    data class Error(val message: String) : CheckoutUiState
}

class SubscriptionViewModel(
    private val userId: String,
    private val isSignedIn: Boolean,
    private val paymentGateway: PaymentGateway,
    private val quotaStore: FreeQuotaStore? = null
) : ViewModel() {

    val plans: List<SubscriptionPlan> = SubscriptionCatalog.PLANS
    val isBackendConfigured: Boolean get() = paymentGateway.isBackendConfigured()

    private val _subscription = MutableStateFlow(UserSubscription())
    val subscription: StateFlow<UserSubscription> = _subscription.asStateFlow()

    private val _checkoutState = MutableStateFlow<CheckoutUiState>(CheckoutUiState.Idle)
    val checkoutState: StateFlow<CheckoutUiState> = _checkoutState.asStateFlow()

    private val _lastPendingTxId = MutableStateFlow<String?>(null)
    val lastPendingTxId: StateFlow<String?> = _lastPendingTxId.asStateFlow()

    private val _chatQuota = MutableStateFlow(quotaStore?.getSnapshot(QuotaFeature.CHAT))
    val chatQuota: StateFlow<DailyQuotaSnapshot?> = _chatQuota.asStateFlow()

    init {
        if (isSignedIn && userId != "local_guest") {
            viewModelScope.launch {
                paymentGateway.observeSubscription(userId).collect { verifiedSub ->
                    _subscription.value = verifiedSub
                }
            }
        }
    }

    fun isPremiumActive(nowMs: Long = System.currentTimeMillis()): Boolean {
        return _subscription.value.isCurrentlyActive(nowMs)
    }

    fun canUseFeature(feature: QuotaFeature): Boolean {
        val store = quotaStore ?: return true
        return store.canUse(feature, isPremiumActive())
    }

    fun recordFeatureUse(feature: QuotaFeature) {
        val store = quotaStore ?: return
        val updated = store.recordUse(feature, isPremiumActive())
        if (feature == QuotaFeature.CHAT) {
            _chatQuota.value = updated
        }
    }

    fun refreshQuota() {
        _chatQuota.value = quotaStore?.getSnapshot(QuotaFeature.CHAT)
    }

    fun startCheckout(plan: SubscriptionPlan, provider: PaymentProvider) {
        if (!isSignedIn) {
            _checkoutState.value = CheckoutUiState.Error(
                "Connectez-vous avec Google avant d'effectuer un paiement. Le mode gratuit reste accessible sans inscription."
            )
            return
        }
        if (!paymentGateway.isBackendConfigured()) {
            _checkoutState.value = CheckoutUiState.Error(
                "Le serveur de paiement Wave Business n'est pas encore configuré pour cette version. Aucun montant n'a été débité."
            )
            return
        }
        _checkoutState.value = CheckoutUiState.CreatingSession
        viewModelScope.launch {
            paymentGateway.createCheckoutSession(plan.id, provider)
                .onSuccess { session ->
                    _lastPendingTxId.value = session.txId
                    _checkoutState.value = CheckoutUiState.RedirectReady(session)
                }
                .onFailure { err ->
                    _checkoutState.value = CheckoutUiState.Error(
                        err.localizedMessage ?: "Impossible d'ouvrir la session de paiement sécurisée."
                    )
                }
        }
    }

    fun markBrowserOpened(txId: String) {
        _lastPendingTxId.value = txId
        _checkoutState.value = CheckoutUiState.PendingConfirmation(
            txId = txId,
            message = "Finalisez le paiement dans Wave Business, puis appuyez sur « Vérifier mon paiement »."
        )
    }

    fun verifyPendingTransaction(txId: String? = _lastPendingTxId.value) {
        if (txId.isNullOrBlank()) {
            refreshVerifiedSubscription()
            return
        }
        if (!isSignedIn) {
            _checkoutState.value = CheckoutUiState.Error(
                "Connectez-vous avec Google pour vérifier votre transaction."
            )
            return
        }
        _checkoutState.value = CheckoutUiState.Verifying(txId)
        viewModelScope.launch {
            paymentGateway.verifyTransaction(txId)
                .onSuccess { result ->
                    _subscription.value = result.subscription
                    when {
                        result.status == SubscriptionStatus.ACTIVE && result.subscription.isCurrentlyActive() -> {
                            _lastPendingTxId.value = null
                            _checkoutState.value = CheckoutUiState.Confirmed(
                                txId = txId,
                                message = "Paiement confirmé par le serveur. YA FATOU AI Premium est actif !"
                            )
                        }
                        result.status == SubscriptionStatus.PENDING -> {
                            _checkoutState.value = CheckoutUiState.PendingConfirmation(
                                txId = txId,
                                message = "Transaction toujours en attente de confirmation Wave Business. Premium reste inactif tant que le paiement n'est pas validé."
                            )
                        }
                        else -> {
                            _lastPendingTxId.value = null
                            _checkoutState.value = CheckoutUiState.Error(
                                "Le paiement n'a pas été validé (statut : ${result.status.name}). Aucun accès Premium n'a été activé."
                            )
                        }
                    }
                }
                .onFailure { err ->
                    _checkoutState.value = CheckoutUiState.Error(
                        err.localizedMessage ?: "Vérification serveur impossible pour le moment."
                    )
                }
        }
    }

    fun refreshVerifiedSubscription() {
        if (!isSignedIn) return
        if (!paymentGateway.isBackendConfigured()) return
        viewModelScope.launch {
            paymentGateway.refreshSubscription()
                .onSuccess { _subscription.value = it }
        }
    }

    fun clearCheckoutMessage() {
        _checkoutState.value = CheckoutUiState.Idle
    }

    companion object {
        fun provideFactory(
            userId: String,
            isSignedIn: Boolean,
            paymentGateway: PaymentGateway,
            quotaStore: FreeQuotaStore?
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SubscriptionViewModel(userId, isSignedIn, paymentGateway, quotaStore) as T
            }
        }
    }
}
