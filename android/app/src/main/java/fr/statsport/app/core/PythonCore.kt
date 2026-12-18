package fr.statsport.app.core

import android.content.Context
import com.chaquopy.PyObject
import com.chaquopy.PythonPlugin

/**
 * Accès fin à l'interpréteur Python embarqué (Chaquopy).
 *
 * Toutes les méthodes du module `core` (app/src/main/python/core.py)
 * retournent une chaîne JSON parsée côté Kotlin. Les appels sont bloquants :
 * toujours les lancer sur un thread de fond (voir [Repository]).
 */
object PythonCore {

    private var plugin: PythonPlugin? = null
    private var coreModule: PyObject? = null

    fun init(context: Context) {
        if (plugin == null) {
            plugin = PythonPlugin(context.applicationContext)
        }
    }

    /**
     * Appelle une méthode du module `core` et retourne la chaîne JSON résultante.
     * `args` peut contenir des String / Int / Boolean / Kotlin lambda
     * (utilisées côté Python comme callbacks de progression).
     */
    fun call(method: String, vararg args: Any?): String {
        val py = requireNotNull(plugin) { "PythonCore.init() non appelé" }.python
        val module = coreModule ?: py.importModule("core").also { coreModule = it }
        val result = module.callMethod(method, *args)
        return result.toString()
    }
}
