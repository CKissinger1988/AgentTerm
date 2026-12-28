package dev.clydevibe.env

import java.math.BigInteger

/** Semantic version ordering for GitHub release tags and Android versionName values. */
internal object VersionComparator {
    private data class Version(val numbers: List<BigInteger>, val prerelease: List<String>?)

    fun compare(left: String, right: String): Int {
        val a = parse(left) ?: return left.compareTo(right)
        val b = parse(right) ?: return left.compareTo(right)
        for (index in 0 until maxOf(a.numbers.size, b.numbers.size)) {
            val av = a.numbers.getOrElse(index) { BigInteger.ZERO }
            val bv = b.numbers.getOrElse(index) { BigInteger.ZERO }
            val order = av.compareTo(bv)
            if (order != 0) return order
        }
        if (a.prerelease == null) return if (b.prerelease == null) 0 else 1
        if (b.prerelease == null) return -1
        for (index in 0 until maxOf(a.prerelease.size, b.prerelease.size)) {
            val av = a.prerelease.getOrNull(index) ?: return -1
            val bv = b.prerelease.getOrNull(index) ?: return 1
            val ai = av.toBigIntegerOrNull()
            val bi = bv.toBigIntegerOrNull()
            val order = when {
                ai != null && bi != null -> ai.compareTo(bi)
                ai != null -> -1
                bi != null -> 1
                else -> av.compareTo(bv)
            }
            if (order != 0) return order
        }
        return 0
    }

    private fun parse(raw: String): Version? {
        val value = raw.trim().removePrefix("v").substringBefore('+')
        val pieces = value.split('-', limit = 2)
        val numbers = pieces[0].split('.')
        if (numbers.isEmpty() || numbers.any { it.isEmpty() || it.any { ch -> !ch.isDigit() } }) return null
        val numeric = numbers.map { it.toBigIntegerOrNull() ?: return null }
        val prerelease = pieces.getOrNull(1)?.split('.')?.also { ids ->
            if (ids.isEmpty() || ids.any { it.isEmpty() }) return null
        }
        return Version(numeric, prerelease)
    }
}
