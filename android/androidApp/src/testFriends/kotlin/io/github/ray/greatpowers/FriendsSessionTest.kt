package io.github.ray.greatpowers

import androidx.compose.ui.window.SecureFlagPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FriendsSessionTest {
    @Test
    fun readWithoutOrderConfirmationPreservesRetry() {
        for (error in listOf(-1, 401, 500, 0)) {
            assertEquals(0, errorAfterFriendsReconnect(error, awaitingConfirmation = true))
        }
    }

    @Test
    fun anOldActivityCanFinishSavingAfterTheNewBoardHasOpened() {
        val orders = listOf(listOf("pic", "Move", "bel"))
        val late = Submission(2, orders)
        assertEquals(true, restoreFriendsOrders(null, late))
        assertEquals(true, restoreFriendsOrders(Submission(2, emptyList()), late))
        assertEquals(false, restoreFriendsOrders(Submission(2, orders), late))
        assertEquals(false, restoreFriendsOrders(late, null))
    }

    @Test
    fun aReadCannotConfirmAnOrderThePhoneFailedToSave() {
        assertEquals(-2, errorAfterFriendsReconnect(-2, awaitingConfirmation = true))
        assertEquals(0, errorAfterFriendsReconnect(0, awaitingConfirmation = false))
    }

    @Test
    fun onlyDefinitiveOrderRejectionsUnlockTheBoard() {
        for (code in listOf(400, 404, 409, 422)) assertEquals(true, ApiFailure(code).rejected)
        for (code in listOf(401, 408, 429, 500, 503)) assertEquals(false, ApiFailure(code).rejected)
    }

    @Test
    fun recoveredConnectionClearsConnectionErrors() {
        assertNull(errorAfterFriendsReconnect(-1, awaitingConfirmation = false))
        assertNull(errorAfterFriendsReconnect(401, awaitingConfirmation = false))
        assertEquals(422, errorAfterFriendsReconnect(422, awaitingConfirmation = false))
    }

    @Test
    fun pollingSlowsWhenLittleCanChange() {
        assertEquals(2_500L, friendsPollMillis("running", paused = false, disconnected = false))
        assertEquals(2_500L, friendsPollMillis("waiting", paused = false, disconnected = false))
        assertEquals(5_000L, friendsPollMillis(null, paused = false, disconnected = false))
        assertEquals(7_500L, friendsPollMillis("running", paused = true, disconnected = false))
        assertEquals(30_000L, friendsPollMillis("finished", paused = false, disconnected = true))
    }

    @Test
    fun eachLobbyErrorHasTheRightAction() {
        assertEquals(LobbyProblem.JOIN_CODE, friendsLobbyProblem(FriendsAction.JOIN, 404, false))
        assertEquals(LobbyProblem.ROOM_UNAVAILABLE, friendsLobbyProblem(FriendsAction.OPEN, 404, false))
        assertEquals(LobbyProblem.CANCEL_STARTED, friendsLobbyProblem(FriendsAction.CANCEL, 409, false))
        assertEquals(LobbyProblem.TURN_CHANGED, friendsLobbyProblem(FriendsAction.SUBMIT, 409, false))
        assertEquals(LobbyProblem.OFFLINE, friendsLobbyProblem(FriendsAction.LIST, 0, true))
        assertEquals(LobbyProblem.REQUEST_UNCONFIRMED, friendsLobbyProblem(FriendsAction.CREATE, 0, true))
        assertEquals(LobbyProblem.CREATE_DISABLED, friendsLobbyProblem(FriendsAction.CREATE, 403, false))
    }

    @Test
    fun roomReadDoesNotUnlockOrHideRateLimitedOrders() {
        assertEquals(429, errorAfterFriendsReconnect(429, awaitingConfirmation = true))
        assertEquals(false, ApiFailure(429).rejected)
        assertEquals(false, ApiFailure(429, "waiting_room_limit").rejected)
    }

    @Test
    fun waitingRoomLimitIsDistinctFromRateLimit() {
        assertEquals(
            LobbyProblem.WAITING_ROOMS,
            friendsLobbyProblem(FriendsAction.CREATE, 429, disconnected = false, code = "waiting_room_limit"),
        )
        assertEquals(
            LobbyProblem.RATE_LIMITED,
            friendsLobbyProblem(FriendsAction.CREATE, 429, disconnected = false, code = "rate_limited"),
        )
        assertEquals(
            LobbyProblem.RATE_LIMITED,
            friendsLobbyProblem(FriendsAction.LIST, 429, disconnected = false, code = "waiting_room_limit"),
        )
        assertEquals(
            LobbyProblem.RATE_LIMITED,
            friendsLobbyProblem(FriendsAction.CREATE, 429, disconnected = false),
        )
        assertEquals(
            LobbyProblem.RATE_LIMITED,
            friendsLobbyProblem(FriendsAction.CREATE, 429, disconnected = false, code = "other"),
        )
    }

    @Test
    fun explicitPasteAcceptsOnlyACompleteCode() {
        assertEquals("ABCD2345", pastedFriendsCode("abcd 2345"))
        assertEquals("ABCD2345", pastedFriendsCode("ABCD-2345"))
        assertNull(pastedFriendsCode("ABCD23450"))
        assertNull(pastedFriendsCode("https://example.com/ABCD2345"))
        assertNull(pastedFriendsCode("0123456789abcdef".repeat(4)))
    }

    @Test
    fun parseInviteInputNormalizesCodesAndPreservesCaseSensitivePass() {
        assertEquals("ABCD-2345", formatInviteCode("ABCD2345"))
        assertEquals(ParsedInvite("ABCD2345", null), parseInviteInput("ABCD-2345"))
        assertEquals(ParsedInvite("ABCD2345", null), parseInviteInput("abcd 2345"))
        assertEquals(ParsedInvite("ABCD2345", null), parseInviteInput("ABCD\u20132345"))
        assertEquals(ParsedInvite("ABCD2345", null), parseInviteInput("ABCD\u20142345"))
        assertEquals(ParsedInvite("ABCD2345", null), parseInviteInput("ABCD\u00A02345"))
        assertEquals(ParsedInvite("ABCD2345", null), parseInviteInput("\uFEFF abcd\u200B-2345 \u200B"))

        // Never map 0->O, 1->I, 8->B, and reject 9
        assertNull(parseInviteInput("0BCD2345"))
        assertNull(parseInviteInput("1BCD2345"))
        assertNull(parseInviteInput("8BCD2345"))
        assertNull(parseInviteInput("9BCD2345"))

        // Trailing dot, empty pass, invalid pass, multiple dots fail closed
        assertNull(parseInviteInput("ABCD2345."))
        assertNull(parseInviteInput("ABCD2345.not-a-valid-pass"))
        assertNull(parseInviteInput("ABCD2345.aaaaaaaaaaaaaaaaaaaaa"))
        val validPass = "aB3-cD4_eF5gH6iJ7kL8mQ"
        assertNull(parseInviteInput("ABCD2345.$validPass.extra"))
        assertEquals(ParsedInvite("ABCD2345", validPass), parseInviteInput("abcd-2345.$validPass"))
        assertEquals(ParsedInvite("ABCD2345", validPass), parseInviteInput("\u200B  abcd\u20132345.$validPass\uFEFF"))
        assertEquals(ParsedInvite("ABCD2345", validPass), parseInviteInput("abcd\u2011\u202F2345.$validPass"))
        assertEquals(ParsedInvite("ABCD2345", validPass), parseInviteInput("abcd\u2010\u2012\u2212\u2009\u200D2345.$validPass"))
    }

    @Test
    fun qrDialogPropertiesEnablesSecureFlagOnlyForLegacyFullInvite() {
        val secured = qrDialogProperties(secure = true)
        assertEquals(SecureFlagPolicy.SecureOn, secured.securePolicy)
        assertEquals(false, secured.usePlatformDefaultWidth)
        val plain = qrDialogProperties(secure = false)
        assertEquals(SecureFlagPolicy.Inherit, plain.securePolicy)
        assertEquals(false, plain.usePlatformDefaultWidth)
    }
}
