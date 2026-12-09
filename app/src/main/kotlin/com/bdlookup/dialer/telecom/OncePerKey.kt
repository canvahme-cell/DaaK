package com.bdlookup.dialer.telecom

import java.util.Collections
import java.util.IdentityHashMap

/**
 * Lets an action run at most once per key (compared by identity). Used so a call can only be
 * answered once even if two Answer paths fire together (swipe + notification, double tap).
 */
class OncePerKey<K : Any> {
    private val done: MutableSet<K> = Collections.newSetFromMap(IdentityHashMap())

    /** @return true the first time for [key], false afterwards (until [forget]). */
    @Synchronized
    fun tryMark(key: K): Boolean = done.add(key)

    @Synchronized
    fun forget(key: K) {
        done.remove(key)
    }

    @Synchronized
    fun clear() = done.clear()
}
