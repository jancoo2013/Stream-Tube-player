// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

@androidx.annotation.OptIn(UnstableApi::class)
internal fun meteredSourceFactory(
    delegate: DataSource.Factory, kind: StreamKind, meter: StreamTraffic,
    trace: PlaybackTrace.Session? = null, sourceId: Int = 0
): DataSource.Factory = DataSource.Factory {
    delegate.createDataSource().also { source ->
        source.addTransferListener(object : TransferListener {
            override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
            private var firstPayload = false

            override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
                firstPayload = isNetwork && trace?.recording() == true
            }
            override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
            override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
                meter.add(kind, bytesTransferred, isNetwork)
                if (firstPayload && bytesTransferred > 0) {
                    firstPayload = false
                    trace?.add(PlaybackTrace.Event.MEDIA_FIRST_PAYLOAD,
                        sourceId.toLong(), kind.ordinal.toLong(), bytesTransferred.toLong())
                }
            }
        })
    }
}
