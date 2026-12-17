package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class AiSpace(val label: String, val shortLabel: String) {
    CHAT("Assistant IA", "Chat"),
    WEB("Recherche Web", "Web"),
    STUDIES("Espace Études", "Études"),
    CODE("Programmation", "Code"),
    DOCS("Docs & Médias", "Docs"),
    IMAGE("Studio Images", "Images"),
    VOICE("Assistant Vocal", "Vocal"),
    TRANSLATE("Traducteur", "Traduire")
}

enum class SchoolLevel(val label: String, val subtitle: String) {
    COLLEGE("Collège", "6e – 3e · Bases claires & progressives"),
    LYCEE("Lycée", "Seconde – Terminale · Bac & méthodologie"),
    UNIVERSITE("Université", "Licence – Master · Rigueur académique"),
    PRO("Professionnel", "Expertise terrain & synthèse rapide")
}

enum class ReasoningMode(val label: String, val description: String) {
    FAST("Rapide", "Réponses quasi instantanées"),
    BALANCED("Équilibré", "Précision et fluidité"),
    DEEP("Approfondi", "Raisonnement détaillé pas à pas")
}

enum class StudyMode(val label: String) {
    COURSE("Cours complet"),
    EXERCISES("Exercices + Corrigés"),
    SUMMARY("Résumé structuré"),
    EXPLAIN("Explication simple")
}

enum class CodeLanguage(val label: String) {
    ANDROID("Android"),
    KOTLIN("Kotlin"),
    JAVA("Java"),
    PYTHON("Python"),
    JAVASCRIPT("JavaScript"),
    HTML("HTML"),
    CSS("CSS"),
    SQL("SQL"),
    REACT("React"),
    FLUTTER("Flutter")
}

enum class CodeTaskMode(val label: String) {
    GENERATE("Générer"),
    DEBUG("Déboguer"),
    OPTIMIZE("Optimiser"),
    EXPLAIN("Expliquer")
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "Utilisateur YA FATOU",
    val email: String? = null,
    val language: String = "fr",
    val schoolLevel: String = SchoolLevel.LYCEE.name,
    val themeMode: String = "OBSIDIAN_NEON",
    val webSearchDefault: Boolean = false,
    val autoReadAloud: Boolean = false,
    val reasoningMode: String = ReasoningMode.BALANCED.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val space: String = AiSpace.CHAT.name,
    val lastPreview: String = "",
    val webSearchEnabled: Boolean = false,
    val messageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = "user",
    val content: String = "",
    val space: String = AiSpace.CHAT.name,
    val attachmentLabel: String? = null,
    val attachmentMime: String? = null,
    val webGrounded: Boolean = false,
    val sourcesSummary: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FavoriteItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val content: String = "",
    val space: String = AiSpace.CHAT.name,
    val tags: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SearchHistoryEntry(
    @DocumentId val id: String = "",
    val userId: String = "",
    val query: String = "",
    val summary: String = "",
    val space: String = AiSpace.WEB.name,
    @ServerTimestamp val createdAt: Timestamp? = null
)

data class MediaAttachment(
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val kind: AttachmentKind,
    val extractedText: String? = null,
    val inlineBytes: ByteArray? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MediaAttachment) return false
        return uriString == other.uriString && displayName == other.displayName && mimeType == other.mimeType
    }

    override fun hashCode(): Int {
        var result = uriString.hashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + mimeType.hashCode()
        return result
    }
}

enum class AttachmentKind(val label: String) {
    IMAGE("Image"),
    VIDEO("Vidéo"),
    PDF("PDF"),
    CODE_OR_TEXT("Document / Code")
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface AiStreamState {
    data object Idle : AiStreamState
    data object Loading : AiStreamState
    data class Streaming(val text: String, val sourcesSummary: String? = null) : AiStreamState
    data class Success(val text: String, val sourcesSummary: String? = null) : AiStreamState
    data class Error(val message: String) : AiStreamState
}

sealed interface ImageGenUiState {
    data object Idle : ImageGenUiState
    data object Loading : ImageGenUiState
    data class Success(
        val bitmap: android.graphics.Bitmap,
        val prompt: String
    ) : ImageGenUiState
    data class Error(val message: String) : ImageGenUiState
}
