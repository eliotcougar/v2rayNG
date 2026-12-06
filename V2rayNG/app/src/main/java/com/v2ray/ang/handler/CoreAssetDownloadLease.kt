package com.v2ray.ang.handler

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** A download is owned by the requesting coroutine. A dead caller loses the lease. */
internal class CoreAssetDownloadLease(private val ownerIsActive: () -> Boolean) : Binder() {
    private val lastContact = AtomicLong(System.nanoTime())

    fun wasContactedWithin(timeoutMillis: Long): Boolean {
        val contact = lastContact.get()
        return contact != CLOSED && System.nanoTime() - contact < TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    }

    fun close() {
        lastContact.set(CLOSED)
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code != CHECK_ACTIVE || reply == null) return super.onTransact(code, data, reply, flags)
        val contact = lastContact.get()
        val active = contact != CLOSED && ownerIsActive() && lastContact.compareAndSet(contact, System.nanoTime())
        reply.writeNoException()
        reply.writeInt(if (active) 1 else 0)
        return true
    }

    companion object {
        private const val CLOSED = Long.MIN_VALUE
        private const val CHECK_ACTIVE = IBinder.FIRST_CALL_TRANSACTION

        fun isActive(token: IBinder): Boolean {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                if (!token.transact(CHECK_ACTIVE, data, reply, 0)) return false
                reply.readException()
                reply.readInt() == 1
            } catch (_: RemoteException) {
                false
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }
}
