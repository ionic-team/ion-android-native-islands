package io.ionic.libs.ionnativeislandslib

/**
 * Pure boundary around app-owned factory execution. A missing registration and a factory that
 * throws are different failures, but neither may escape the main-loop ledger pass or leave a
 * half-mounted island identity behind.
 */
internal sealed class NIFactoryConstruction<out T> {
    data class Created<T>(val value: T) : NIFactoryConstruction<T>()
    data object Missing : NIFactoryConstruction<Nothing>()
    data class Failed(val errorType: String) : NIFactoryConstruction<Nothing>()

    companion object {
        fun <T> run(factory: (() -> T)?): NIFactoryConstruction<T> {
            if (factory == null) return Missing
            return try {
                Created(factory())
            } catch (error: Exception) {
                Failed(error.javaClass.simpleName.ifEmpty { "Exception" })
            }
        }
    }
}
