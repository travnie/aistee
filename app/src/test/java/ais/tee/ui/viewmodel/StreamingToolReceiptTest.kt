package ais.tee.ui.viewmodel

import ais.tee.data.model.AiProvider
import ais.tee.data.model.CapabilityDecision
import ais.tee.data.model.NativeToolReceipt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingToolReceiptTest {
    private companion object {
        const val MESSAGE_ID = "stream-user-1-gemini"
        const val MODEL = "gemini-test"
    }

    private val receipt = NativeToolReceipt(
        toolName = "codebench_generate_qr",
        inputScope = "Model-selected inline chat text",
        decision = CapabilityDecision.ALLOW,
        destination = "Project Library",
        outcome = "Artifact saved",
    )

    @Test
    fun firstCompletedToolCallCreatesPartialReplyWithReceipt() {
        val messages = upsertStreamingToolReceipt(
            messages = emptyList(),
            messageId = MESSAGE_ID,
            provider = AiProvider.GEMINI,
            model = MODEL,
            receipt = receipt,
        )

        assertEquals(1, messages.size)
        assertTrue(messages.single().isPartial)
        assertEquals(listOf(receipt), messages.single().toolReceipts)
    }

    @Test
    fun laterReceiptStaysOnTheSamePartialReply() {
        val first = upsertStreamingToolReceipt(
            messages = emptyList(),
            messageId = MESSAGE_ID,
            provider = AiProvider.GEMINI,
            model = MODEL,
            receipt = receipt,
        )
        val second = receipt.copy(toolName = "docbench_inspect_text", destination = "Current model turn")

        val messages = upsertStreamingToolReceipt(
            messages = first,
            messageId = MESSAGE_ID,
            provider = AiProvider.GEMINI,
            model = MODEL,
            receipt = second,
        )

        assertEquals(listOf(receipt, second), messages.single().toolReceipts)
    }
    @Test
    fun finalReplyConfirmsOnlyDeliveredSharesAndPreservesRepeatedCalls() {
        val approved = receipt.copy(outcome = "Result share approved; delivery unconfirmed")
        val delivered = approved.copy(outcome = "Result shared")
        val runApproved = receipt.copy(outcome = "Run approved; dispatch or outcome unconfirmed")
        assertEquals(
            listOf(runApproved, delivered, runApproved, approved),
            mergeStreamingToolReceipts(listOf(runApproved, approved, runApproved, approved), listOf(delivered)),
        )
    }

    @Test
    fun unrecordedRepeatedReceiptsKeepProviderOrder() {
        val other = receipt.copy(outcome = "Other")
        assertEquals(listOf(receipt, other, receipt),
            mergeStreamingToolReceipts(listOf(receipt), listOf(receipt, other, receipt)))
    }

    @Test
    fun finalReplyPreservesApprovalAndRepeatedReceiptsWithoutDuplicatingStreamedResults() {
        val approval = receipt.copy(outcome = "Run approved; dispatch or outcome unconfirmed")
        val later = receipt.copy(outcome = "Result withheld")
        assertEquals(
            listOf(approval, receipt, approval, receipt, later),
            mergeStreamingToolReceipts(
                listOf(approval, receipt, approval, receipt),
                listOf(receipt, receipt, later),
            ),
        )
    }

}
