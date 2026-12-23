package app.hexamon.cobblemon.common.command.cqrs

import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission.BIND
import app.hexamon.cobblemon.common.permission.HexamonPermission.INFO
import app.hexamon.cobblemon.common.platform.HexamonPlatform
import io.mockk.every
import io.mockk.mockk
import io.mockk.verifyOrder
import net.minecraft.commands.CommandSourceStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RequestDispatcherTest {
    @RequiresPermission(BIND)
    private data class Rename(
        val name: String
    ) : Command<String?>

    @RequiresPermission(INFO)
    private object ReadName : Query<String?>

    @RequiresPermission(INFO)
    private object ForwardRename : Command<String?>

    private object Unknown : Query<String?>

    private class RenameHandler : CommandHandler<Rename, String?> {
        var name: String? = null

        override fun handle(
            request: Rename,
            context: RequestContext
        ): String? = name.also { name = request.name }
    }

    private class ReadHandler(
        private val state: RenameHandler
    ) : QueryHandler<ReadName, String?> {
        override fun handle(
            request: ReadName,
            context: RequestContext
        ): String? = state.name
    }

    private object ForwardHandler : CommandHandler<ForwardRename, String?> {
        override fun handle(
            request: ForwardRename,
            context: RequestContext
        ): String? = context.send(Rename("Iris"))
    }

    private object Unannotated : QueryHandler<Unknown, String?> {
        override fun handle(
            request: Unknown,
            context: RequestContext
        ): String? = null
    }

    private val write = RenameHandler()
    private val read = ReadHandler(write)
    private val requests = listOf(Rename::class.java, ReadName::class.java, ForwardRename::class.java)
    private val dispatcher = RequestDispatcher(requests, listOf(read, ForwardHandler, write))

    private fun context(vararg grants: HexamonPermission): RequestContext {
        val source = mockk<CommandSourceStack>(relaxed = true)
        val platform = mockk<HexamonPlatform>()
        every { platform.hasPermission(source, any()) } answers { secondArg<HexamonPermission>() in grants }
        return RequestContext(source, platform, dispatcher)
    }

    @Test
    fun `requests with identical nullable result types resolve by concrete class`() {
        val sender = context(BIND, INFO)
        assertEquals(BIND, dispatcher.accessFor(Rename::class.java).permission)
        assertEquals(INFO, dispatcher.accessFor(ReadName::class.java).permission)
        assertNull(sender.send(ReadName))
        assertNull(sender.send(Rename("Blue")))
        val previous: String? = sender.send(Rename("Red"))
        val current: String? = sender.send(ReadName)
        assertEquals("Blue", previous)
        assertEquals("Red", current)
    }

    @Test
    fun `read and write permissions are independent and checked on each request`() {
        val reader = context(INFO)
        val writer = context(BIND)
        writer.send(Rename("Blue"))
        assertThrows(RequestRejected::class.java) { reader.send(Rename("Red")) }
        assertThrows(RequestRejected::class.java) { writer.send(ReadName) }
        assertEquals("Blue", reader.send(ReadName))
    }

    @Test
    fun `nested dispatch checks the original sender against the inner handler permission`() {
        val reader = context(INFO)
        assertThrows(RequestRejected::class.java) { reader.send(ForwardRename) }
        verifyOrder {
            reader.platform.hasPermission(reader.source, INFO)
            reader.platform.hasPermission(reader.source, BIND)
        }
        assertNull(write.name)
        assertNull(context(INFO, BIND).send(ForwardRename))
        assertEquals("Iris", write.name)
    }

    @Test
    fun `registration rejects duplicate missing handlers and unannotated requests`() {
        fun reject(
            message: String,
            vararg handlers: Handler<*, *>
        ) {
            val failure =
                assertThrows(IllegalStateException::class.java) {
                    RequestDispatcher(listOf(ReadName::class.java), handlers.toList())
                }
            assertTrue(failure.message.orEmpty().contains(message), failure.message)
        }
        reject("Duplicate handlers", read, ReadHandler(write))
        reject("Missing handler")
        reject("@RequiresPermission", Unannotated)
    }

    @Test
    fun `unregistered requests fail both permission lookup and dispatch`() {
        val reader = context(INFO)
        assertThrows(IllegalStateException::class.java) { dispatcher.accessFor(Unknown::class.java) }
        assertThrows(IllegalStateException::class.java) { reader.send(Unknown) }
    }
}
