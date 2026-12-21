package fr.statsport.app.core

import android.content.Context
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform

/**
 * Accès fin à l'interpréteur Python embarqué (Chaquopy).
 *
 * Toutes les méthodes du module `core` (app/src/main/python/core.py)
 * retournent une chaîne JSON parsée côté Kotlin. Les appels sont bloquants :
 * toujours les lancer sur un thread de fond (voir [Repository]).
 */
object PythonCore {

    private var pythonInstance: Python? = null
    private var coreModule: PyObject? = null

    fun init(context: Context) {
        if (pythonInstance == null) {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(context.applicationContext))
            }
            pythonInstance = Python.getInstance()
        }
    }

    /**
     * Appelle une méthode du module `core` et retourne la chaîne JSON résultante.
     * `args` peut contenir des String / Int / Boolean / Kotlin lambda
     * (utilisées côté Python comme callbacks de progression).
     */
    fun call(method: String, vararg args: Any?): String {
        val py = requireNotNull(pythonInstance) { "PythonCore.init() non appelé" }
        val module = coreModule ?: py.getModule("core").also { coreModule = it }
        val result = module.callAttr(method, *args)
        return result.toString()
    }
}
