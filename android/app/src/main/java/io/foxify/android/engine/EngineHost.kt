package io.foxify.android.engine

import android.content.Context
import io.foxify.android.data.ServerDirectory
import io.foxify.android.data.Store
import io.foxify.android.data.UsageMeter
import io.foxify.android.net.FxAccounts
import io.foxify.android.net.Guardian
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * One place that owns the engine objects for the process.
 *
 * The UI asks this for what it needs and never constructs a client, a store or a tunnel
 * itself, which keeps the dependency order honest: store -> directory -> core.
 */
object EngineHost {

    lateinit var store: Store
        private set
    lateinit var directory: ServerDirectory
        private set
    lateinit var accounts: FxAccounts
        private set
    lateinit var guardian: Guardian
        private set
    lateinit var usage: UsageMeter
        private set
    lateinit var tunnel: Tunnel
        private set

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The current log, for the copy action on the About screen. */
    fun logs(): String = CoreController.logs.value.joinToString("\n")

    @Volatile
    private var initialised = false

    fun init(context: Context) {
        if (initialised) return
        synchronized(this) {
            if (initialised) return
            val app = context.applicationContext
            store = Store(app)
            directory = ServerDirectory(store)
            accounts = FxAccounts(store)
            guardian = Guardian(store, accounts)
            usage = UsageMeter(store)
            usage.normalise()
            tunnel = Tunnel(app, store, directory, accounts, guardian)
            // The Mozilla directory is worth refreshing in the background: the cache is
            // only a fallback for the first cold start.
            scope.launch { directory.refresh() }
            initialised = true
        }
    }
}
