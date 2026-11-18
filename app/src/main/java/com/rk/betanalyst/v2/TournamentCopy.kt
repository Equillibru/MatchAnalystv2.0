package com.rk.betanalyst.v2

/* Screen wording of the terms, create, invite, void and join screens (COPY.md C2, C12, C13, C14, C19, C28). Pure, so tests can read it. */

/** Plain-language wording of the terms screen (COPY C2 and C28). Pure, so the banned-word test can read it. */
object TermsText {
    const val HEADING = "Adults only"
    const val STATEMENT = "Match Analyst is a simulation. Every balance, stake, payout and prize in it is virtual. Nothing here can be bought, " +
        "cashed out or exchanged for money or anything of value. The app does not place bets with any bookmaker and does not link to one. " +
        "Probabilities are estimates and are often wrong."
    const val AGE = "I am 18 or older."
    const val TERMS = "I accept the terms below."
    const val UNDER_18 = "Match Analyst is for adults. If you are under 18, please sign out."
    // Terms and age confirmation, reachable any time (profile menu, sign-in screens). Statement and points stay as approved in C28.
    const val MENU_TITLE = "Terms and disclaimer"
    const val MENU_HINT = "Read the terms and the disclaimer"
    // Disclaimer (COPY C35): plain language, same tone as C28. Shown on the Terms and disclaimer screen and in Settings > About.
    const val DISCLAIMER_HEADING = "Disclaimer"
    const val DISCLAIMER_LEAD = "Match Analyst is a game played with virtual money. It is not a bookmaker and it gives no betting advice."
    val DISCLAIMER_POINTS = listOf(
        "Virtual money only. Nothing in the app can be bought, cashed out or exchanged for money or anything of value.",
        "Match Analyst is not a bookmaker. It takes no real bets and does not link to a bookmaker.",
        "Probabilities are estimates. They are often wrong, and a high number is not a promise.",
        "The quotes shown come from bookmakers, for information only. They may be out of date or wrong.",
        "Tips of the day and every forecast are not betting advice. Please do not use them to place real bets.",
        "There is no guarantee of any result, and no guarantee that the app is free of mistakes or always available.",
    )
    const val SHORT_POINTS_HEADING = "The terms in short"
    const val SIGN_IN_TO_ACCEPT = "Sign in to accept the terms. You can read them without signing in."
    const val CHECK_FAILED = "We could not check whether you have accepted the terms. Read and accept below; this only records it again."
    const val OUTDATED = "The terms have changed since this version of the app was made. Update the app to continue."
    val POINTS = listOf(
        "Your name and avatar are shown to the people in your tournaments.",
        "Your bets in a tournament are visible to its members from kickoff.",
        "You can turn off sharing and copying of your bets in Settings.",
        "Do not use another person's name or post anything abusive. Members can block and report each other.",
        "You can delete your account from the app. Your tournament bets stay under the name \"Deleted user\".",
    )
}


/** Wording of the create screen (COPY C12) that the banned-word test reads. */
object CreateTournamentText {
    const val RULES_NOTE = "You set the rules once. After the tournament is created nobody can change them, including you."
    const val NO_RULE = "No rule — members choose any stake up to their balance."
    const val MIN_SHARE = "Minimum share of balance — every bet must stake at least the share you choose of the member's balance until their balance is above the threshold."
    const val PRIZE_HELP = "A prize is a title shown on the winner's profile, for example \"Golden Boot\". Prizes are virtual and have no value."
    const val VIRTUAL = "Virtual money only. Nothing here has real-world value."
}


/** Wording of the invite card and the void sheet (COPY C13, C19) that the banned-word test reads. */
object InviteText {
    const val HELP = "Only people with this code or link can join."
    const val NO_CODE_CREATOR = "There is no active code. Make one to invite people."
    const val NO_CODE_MEMBER = "The creator has no active code right now."
    const val VOID_TITLE = "Void this bet?"
    const val REASON_LABEL = "Why is this bet being voided?"
    const val REASON_HELP = "At least 10 characters. Visible to all members."
    const val NONE_TO_CORRECT = "No settled bets to correct yet. Won and lost bets appear here once all their matches have kicked off."
    const val CREATOR_MARK = "Corrected by creator"
}


/** Wording of the join screen (COPY C14) that the banned-word test reads. */
object JoinText {
    const val INTRO = "Type or paste the code you were given. Letter case and spaces are ignored."
    fun startLine(amount: String) = "You start with $amount of virtual money. The rules above cannot change."
    fun alreadyIn(name: String) = "You are already in $name."
}

