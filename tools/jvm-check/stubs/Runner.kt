package testrunner

import java.io.File

fun main(args: Array<String>) {
    val root = File(args[0])
    val classes = root.walkTopDown().filter { it.isFile && it.name.endsWith(".class") && !it.name.contains('$') }
        .map { it.relativeTo(root).path.removeSuffix(".class").replace(File.separatorChar, '.') }
        .filter { it.startsWith(args[1]) }.sorted().toList()
    var pass = 0; var fail = 0
    for (cn in classes) {
        val c = Class.forName(cn)
        val tests = c.declaredMethods.filter { m -> m.annotations.any { it.annotationClass.qualifiedName == "org.junit.Test" } }
        if (tests.isEmpty()) continue
        for (m in tests.sortedBy { it.name }) {
            try {
                val inst = c.getDeclaredConstructor().newInstance()
                m.isAccessible = true
                m.invoke(inst); pass++
            } catch (e: java.lang.reflect.InvocationTargetException) {
                fail++; val t = e.targetException
                println("FAIL ${c.simpleName}.${m.name}: ${t.javaClass.simpleName}: ${t.message?.take(400)}")
                t.stackTrace.firstOrNull { it.className.startsWith("com.rk") }?.let { println("     at $it") }
            } catch (e: Throwable) { fail++; println("ERROR ${c.simpleName}.${m.name}: $e") }
        }
    }
    println("TESTS: $pass passed, $fail failed")
}
