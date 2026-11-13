package com.rk.betanalyst.engine

import com.rk.betanalyst.core.TournamentRules

/**
 * User staking rule: stake at least minStakeFraction of the balance while balance <= stakeThreshold;
 * above it use stakeFractionAbove (or minStakeFraction when the user has not set one).
 */
object Staking {

    fun fraction(balance: Double, rules: TournamentRules): Double {
        if (balance <= rules.stakeThreshold) return rules.minStakeFraction
        return rules.stakeFractionAbove ?: rules.minStakeFraction
    }

    fun stake(balance: Double, rules: TournamentRules): Double {
        if (balance <= 0.0) return 0.0
        return Fmt.round2(balance * fraction(balance, rules))
    }

    fun notes(balance: Double, rules: TournamentRules): List<String> {
        val out = mutableListOf<String>()
        if (balance <= 0.0) {
            out.add("Balance is 0 — set the tournament's starting balance (or log a result) so a stake can be suggested.")
            return out
        }
        val f = fraction(balance, rules)
        if (balance <= rules.stakeThreshold) {
            out.add(
                "Stake ${Fmt.dec(balance * f, 2)} = ${Fmt.pct(f)} of balance ${Fmt.dec(balance, 2)} " +
                    "(your rule while balance is at or below ${Fmt.dec(rules.stakeThreshold, 0)})."
            )
        } else if (rules.stakeFractionAbove == null) {
            out.add(
                "Balance is above ${Fmt.dec(rules.stakeThreshold, 0)} but no stake fraction for this range is set — " +
                    "using ${Fmt.pct(f)} for now; set 'stake fraction above threshold' in the tournament rules."
            )
        } else {
            out.add("Stake ${Fmt.dec(balance * f, 2)} = ${Fmt.pct(f)} of balance (above-threshold rule).")
        }
        return out
    }
}
