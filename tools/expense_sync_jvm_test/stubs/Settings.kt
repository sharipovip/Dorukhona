package com.darmon.app.data.sync
class SyncSettings(var token:String?,var org:String?) {
 suspend fun accessTokenValue()=token
 suspend fun orgIdValue()=org
}
