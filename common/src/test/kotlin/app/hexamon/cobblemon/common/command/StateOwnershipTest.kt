package app.hexamon.cobblemon.common.command

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.battle.TrainerSeries
import app.hexamon.cobblemon.common.binding.BindingManager
import app.hexamon.cobblemon.common.binding.TrainerTravel
import app.hexamon.cobblemon.common.command.cqrs.Handler
import app.hexamon.cobblemon.common.command.cqrs.RequestDispatcher
import app.hexamon.cobblemon.common.command.cqrs.commands.BindCommandHandler
import app.hexamon.cobblemon.common.command.cqrs.commands.CancelSeriesCommandHandler
import app.hexamon.cobblemon.common.command.cqrs.commands.ReloadCommandHandler
import app.hexamon.cobblemon.common.command.cqrs.commands.SetCaptureCommandHandler
import app.hexamon.cobblemon.common.command.cqrs.commands.StartSeriesCommandHandler
import app.hexamon.cobblemon.common.command.cqrs.commands.TeleportCommandHandler
import app.hexamon.cobblemon.common.command.cqrs.commands.UnbindCommandHandler
import app.hexamon.cobblemon.common.discovery.ClassDiscovery
import app.hexamon.cobblemon.common.storage.BindingRepository
import app.hexamon.cobblemon.common.storage.BindingSavedData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.Handle
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes

/**
 * Saving a trainer in the editor and running `/hexamon bind` should both end up in BindCommandHandler.
 * We check the compiled calls here because either path could write directly to the repository and
 * still produce exactly the binding the in-game test expects.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
internal class StateOwnershipTest {
    private val classes = ClassDiscovery.classes(HexamonCobblemon::class.java)
    private val calls = classes.flatMap(::callsFrom)

    @Test
    fun `only the corresponding command handler may issue each write`() {
        assertOwner(BindingManager::class.java, "bind", BindCommandHandler::class.java)
        assertOwner(BindingManager::class.java, "unbind", UnbindCommandHandler::class.java)
        assertOwner(TrainerTravel::class.java, "visit", TeleportCommandHandler::class.java)
        assertOwner(HexamonCobblemon::class.java, "reload", ReloadCommandHandler::class.java)
        assertOwner(HexamonCobblemon::class.java, "setCaptureEnabled", SetCaptureCommandHandler::class.java)
        assertOwner(TrainerSeries::class.java, "start", StartSeriesCommandHandler::class.java)
        assertOwner(TrainerSeries::class.java, "cancel", CancelSeriesCommandHandler::class.java)
    }

    @Test
    fun `only the binding manager may write through the repository or concrete saved data`() {
        for (write in listOf("putNpcBinding", "putClassBinding", "removeNpcBinding", "removeClassBinding")) {
            assertOwner(BindingRepository::class.java, write, BindingManager::class.java)
        }
    }

    @Test
    fun `the dispatcher is the only caller of generic and concrete handlers`() {
        assertOwner(Handler::class.java, "handle", RequestDispatcher::class.java)
    }

    private fun assertOwner(
        target: Class<*>,
        method: String,
        expected: Class<*>
    ) {
        // A call to putNpcBinding can show up under BindingRepository or BindingSavedData,
        // depending on the type the caller used.
        val targets =
            (classes + target + BindingSavedData::class.java)
                .filter(target::isAssignableFrom)
                .map { it.name }
                .toSet()
        val sites = calls.filter { it.owner in targets && it.method == method }
        assertEquals(setOf(expected), sites.map { it.caller }.toSet()) {
            "Expected only ${expected.name} to call ${target.name}.$method. Found " +
                sites.joinToString { "${it.caller.name}.${it.from}" }.ifEmpty { "no calls" }
        }
    }
}

private data class Call(
    val caller: Class<*>,
    val from: String,
    val owner: String,
    val method: String
)

private fun callsFrom(caller: Class<*>): List<Call> {
    val collector = CallCollector(caller)
    val resource = "/${caller.name.replace('.', '/')}.class"
    checkNotNull(caller.getResourceAsStream(resource)) { "Missing $resource" }.use {
        ClassReader(it).accept(collector, ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
    }
    return collector.calls
}

private class CallCollector(
    private val caller: Class<*>
) : ClassVisitor(Opcodes.ASM9) {
    val calls = mutableListOf<Call>()

    override fun visitMethod(
        access: Int,
        name: String,
        descriptor: String,
        signature: String?,
        exceptions: Array<out String>?
    ): MethodVisitor {
        val bridge = access and Opcodes.ACC_BRIDGE != 0

        fun record(
            owner: String,
            method: String
        ) {
            val target = owner.replace('/', '.')
            // Kotlin generates a second handle() that calls the typed one on the same handler.
            val handleBridge = bridge && name == "handle"
            if (handleBridge && caller.name == target && method == name) return

            // For example, Kotlin compiles TrainerUi.open as open$common.
            calls += Call(caller, name, target, method.substringBefore('$'))
        }

        fun recordHandle(handle: Handle) {
            if (handle.tag in Opcodes.H_INVOKEVIRTUAL..Opcodes.H_INVOKEINTERFACE) record(handle.owner, handle.name)
        }

        return object : MethodVisitor(Opcodes.ASM9) {
            override fun visitMethodInsn(
                opcode: Int,
                owner: String,
                name: String,
                descriptor: String,
                isInterface: Boolean
            ) = record(owner, name)

            override fun visitLdcInsn(value: Any) {
                if (value is Handle) recordHandle(value)
            }

            override fun visitInvokeDynamicInsn(
                name: String,
                descriptor: String,
                bootstrapMethodHandle: Handle,
                vararg bootstrapMethodArguments: Any
            ) {
                bootstrapMethodArguments.filterIsInstance<Handle>().forEach(::recordHandle)
            }
        }
    }
}
