package com.rk.betanalyst.v2

import org.junit.Assert.assertEquals
import org.junit.Test

class ServerNotUpdatedTest {
    @Test fun missingFunctionSaysTheServerNeedsUpdating() {
        val e = BetParsers.error(404, """{"code":"PGRST202","message":"Could not find the function public.delete_tournament(p_tournament_id) in the schema cache"}""")
        assertEquals(TournamentManage.SERVER_NOT_UPDATED, TournamentManage.errorText(e, TournamentManage.Action.DELETE))
        assertEquals(TournamentManage.SERVER_NOT_UPDATED, TournamentManage.errorText(e, TournamentManage.Action.LEAVE))
    }

    @Test fun otherUnknownErrorsKeepTheGeneralText() {
        val e = BetError("SOMETHING_ELSE", null, 400)
        assertEquals("Something went wrong. The tournament was not deleted.", TournamentManage.errorText(e, TournamentManage.Action.DELETE))
    }
}
