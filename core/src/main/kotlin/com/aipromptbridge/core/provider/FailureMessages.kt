package com.aipromptbridge.core.provider

import com.aipromptbridge.core.http.NetworkProblem

/**
 * What a person reads when a request failed: [message] says what happened and what to try, in plain words;
 * [detail] is the technical line from the provider (status code and its own error text) for anyone who needs it, or null.
 */
data class UserFacingError(val message: String, val detail: String? = null) {
    /** Both parts as one block of text, for places that show a single string. */
    val full: String get() = if (detail == null) message else "$message\n$detail"
}

/**
 * Turns a [GenerateResult.Failure] into words a person can act on. Pure text logic, so it is tested without Android.
 *
 * The raw [GenerateResult.Failure.message] ("HTTP 429: Resource has been exhausted...") stays available as [UserFacingError.detail];
 * it is never replaced, only explained. Provider error texts are shown as the provider wrote them and are never rewritten.
 */
object FailureMessages {

    fun describe(failure: GenerateResult.Failure): UserFacingError {
        // The "No API key" text already says what to do.
        if (failure.kind == FailureKind.NO_API_KEY) return UserFacingError(failure.message)
        val raw = failure.message
        return UserFacingError(explain(failure), raw.takeIf { it.isNotBlank() })
    }

    private fun explain(failure: GenerateResult.Failure): String {
        val status = failure.statusCode
        val raw = failure.message
        return when {
            failure.kind == FailureKind.NETWORK -> network(failure.networkProblem)

            status == 401 -> "The API key was not accepted. Check it under Settings > API keys."
            status == 403 -> "Access was refused. The API key may not be allowed to use this model or region. Check it under Settings > API keys."
            status == 402 -> "The provider says this account has no credit left. Add credit with the provider, or use another API key."
            status == 429 -> limit(raw)
            status == 404 -> "The provider does not know this model or address (HTTP 404). Check the model name and the Base URL in your connection profile."
            status == 408 || status == 504 -> "The provider took too long to answer. Try again."
            status == 413 -> "The request was too large for the provider. For a Snip, select a smaller area."
            status == 529 || status == 503 -> "The provider is overloaded right now. Wait a moment and try again."
            status != null && status >= 500 -> "The provider had a problem on its side (HTTP $status). Try again in a moment."

            // Errors announced inside an event stream carry no HTTP status; read them by kind.
            failure.kind == FailureKind.AUTH_OR_QUOTA ->
                if (looksLikeLimit(raw)) limit(raw) else "The provider refused the request. Check your API key and plan under Settings > API keys."

            failure.kind == FailureKind.SERVER -> "The provider had a problem on its side. Try again in a moment."
            failure.kind == FailureKind.EMPTY -> "The model returned an empty answer. Try again, or pick another model."
            failure.kind == FailureKind.PARSE -> "The provider did not return a usable answer. Try again, or rephrase the request."
            status != null -> "The provider rejected the request (HTTP $status). Check the model name and settings in your connection profile."
            else -> "The request failed. Try again."
        }
    }

    private fun network(problem: NetworkProblem?): String = when (problem) {
        NetworkProblem.NO_CONNECTION -> "Could not reach the provider. Check your internet connection and try again."
        NetworkProblem.TIMEOUT -> "The provider did not answer in time. Check your connection and try again."
        NetworkProblem.SECURE_CONNECTION -> "A secure connection to the provider could not be made. Check the date and time on this device, any VPN or proxy, and the Base URL."
        NetworkProblem.INTERRUPTED -> "The connection broke off before the answer was finished. Try again."
        NetworkProblem.OTHER, null -> "There was a network problem. Check your internet connection and try again."
    }

    /** 429, or a stream error that is one: a rate limit clears by itself, a used-up quota does not. */
    private fun limit(raw: String): String =
        if (looksLikeQuota(raw)) {
            "The quota or credit for this API key is used up. Check your plan and billing with the provider, or add another API key."
        } else {
            "Too many requests right now (rate limit). Wait a minute and try again. With several API keys, the app switches between them automatically."
        }

    private fun looksLikeLimit(raw: String): Boolean {
        val text = raw.lowercase()
        return "rate" in text || "quota" in text || "exhausted" in text || "limit" in text || "billing" in text || "credit" in text
    }

    private fun looksLikeQuota(raw: String): Boolean {
        val text = raw.lowercase()
        return "quota" in text || "billing" in text || "credit" in text || "exceeded your current" in text
    }
}
