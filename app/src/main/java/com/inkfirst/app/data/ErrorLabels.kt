package com.inkfirst.app.data

import com.inkfirst.core.GeminiHttpException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException

/**
 * Friendly label for exceptions thrown by the Gemini call path. Collapses
 * the family of "your device can't reach the host" exceptions into a single
 * plain-language line; otherwise falls back to the exception's message, then
 * its class name so nothing surfaces as bare "Unknown error" without a
 * diagnostic hint. Callers use this in place of `e.message ?: "…"`.
 *
 * It used to say "No network. Check WiFi." for that whole family, which was
 * confidently wrong on 2026-09-21: a first-request DNS miss produced it while
 * the WiFi was validated and the API host answered a ping in 19ms, and the
 * reader went off to inspect a connection that was never the problem. The
 * client now retries a failed CONNECTION twice before anything reaches here
 * (see [com.inkfirst.core.KtorGeminiClient]), so this line means three
 * attempts failed — worth blaming the connection for, but not worth naming a
 * cause the app cannot actually see.
 */
fun geminiErrorLabel(e: Throwable): String {
    if (isTimeout(e)) return "Gemini took too long to answer. Try again."
    if (isNoNetworkFailure(e)) return "Couldn't reach Gemini. Check the connection and try again."
    httpStatusOf(e)?.let { return httpLabel(it) }
    e.message?.takeIf { it.isNotBlank() }?.let { return it }
    return e::class.simpleName?.let { "$it (no message)" } ?: "Unknown error"
}

/**
 * What an HTTP refusal says to a reader: one sentence, and where to go and
 * fix it.
 *
 * Read off the STATUS, never off the body. Google's wording is theirs to
 * change, so a label that greps a sentence out of a payload is a label that
 * breaks on a day nobody touched this app — and the payload is the thing we
 * are keeping away from the page in the first place. The bare code stays on
 * the end because a reader filing a report quotes the number, and 404 told
 * the developer something the sentence does not.
 *
 * Every line points at Settings or at the clock, because those are the two
 * things the reader can actually act on. A wrong model name was the case
 * that prompted this (2026-11-11) and it is a 404: the key was fine, the
 * request was fine, and the only thing wrong was a word typed into a field.
 */
private fun httpLabel(status: Int): String {
    val line = when (status) {
        400 -> "Gemini would not accept the request — most often an API key that is not valid. " +
            "Check it in Settings."
        401, 403 -> "Gemini refused the API key. Check it in Settings."
        404 -> "Gemini has no model by that name. Check the model name in Settings."
        429 -> "Gemini is rate-limiting this key. Wait a moment and try again."
        in 500..599 -> "Gemini is having trouble at its end. Try again in a moment."
        else -> "Gemini could not answer that."
    }
    return "$line (HTTP $status)"
}

/**
 * Ktor and the generators both wrap, so the status is looked for down the
 * chain rather than on the throwable that happened to arrive.
 */
private fun httpStatusOf(e: Throwable): Int? {
    var current: Throwable? = e
    while (current != null) {
        (current as? GeminiHttpException)?.status?.let { return it }
        current = current.cause
    }
    return null
}

/**
 * A timeout is not the same failure as an unreachable host and must not
 * borrow its wording: the request DID leave, and telling someone to check a
 * connection that plainly worked sends them to debug the wrong thing.
 */
private fun isTimeout(e: Throwable): Boolean {
    var current: Throwable? = e
    while (current != null) {
        if (current is SocketTimeoutException) return true
        current = current.cause
    }
    return false
}

/**
 * Ktor CIO wraps low-level exceptions, so we walk the cause chain rather
 * than pattern-matching only the top-level throwable.
 */
private fun isNoNetworkFailure(e: Throwable): Boolean {
    var current: Throwable? = e
    while (current != null) {
        when (current) {
            is UnresolvedAddressException,
            is UnknownHostException,
            is ConnectException,
            -> return true
        }
        current = current.cause
    }
    return false
}
