package se.mulle.kortspel.engine

import se.mulle.kortspel.model.Card
import se.mulle.kortspel.model.GameState
import se.mulle.kortspel.model.Rank
import se.mulle.kortspel.model.Suit
import se.mulle.kortspel.model.TablePile

object MulleBotAI {

    fun chooseMove(state: GameState, botIndex: Int): MoveAction {
        val bot = state.players[botIndex]
        val hand = bot.hand
        val piles = state.tablePiles

        // 1. Kolla efter Mulle (högst poäng först)
        for (card in hand.sortedByDescending { it.rank.baseValue }) {
            val mullePile = piles.find { it.isSingleCard && it.cards.first().matchesExact(card) }
            if (mullePile != null) {
                return MoveAction.Capture(card, listOf(mullePile.id))
            }
        }

        // 2. Kolla efter bästa intag (prioritera tabbe, egna byggen, Spader 2 / Ruter 10 / Ess / Spader)
        var bestCapture: Pair<MoveAction.Capture, Int>? = null
        for (card in hand) {
            val target = card.handValue
            val validSubsets = findAllValidCaptureSubsets(piles, target)
            for (subset in validSubsets) {
                val score = evaluateCaptureSubset(subset, piles.size, botIndex)
                if (bestCapture == null || score > bestCapture.second) {
                    bestCapture = Pair(MoveAction.Capture(card, subset.map { it.id }), score)
                }
            }
        }
        if (bestCapture != null) {
            return bestCapture.first
        }

        // 3. Försök skapa ett bygge om boten inte redan har ett bygge
        val hasOwnBuild = piles.any { it.ownerIndex == botIndex }
        if (!hasOwnBuild) {
            for (handCard in hand) {
                for (pile in piles.filter { !it.isLocked }) {
                    val sum = handCard.tableValue + pile.effectiveValue
                    val hasFollowUp = hand.any { it.id != handCard.id && it.handValue == sum }
                    if (hasFollowUp) {
                        return MoveAction.Build(
                            handCard = handCard,
                            selectedPileIds = listOf(pile.id),
                            targetValue = sum,
                            lockBuild = false
                        )
                    }
                }
            }
        }

        // 4. Saka minst värdefulla kort (undvik specialkort och spader om möjligt)
        val discardCard = hand.minByOrNull { card ->
            var weight = card.rank.baseValue
            if (card.isSpecialHandCard) weight += 50
            if (card.suit == Suit.SPADES) weight += 10
            weight
        } ?: hand.first()

        return MoveAction.Discard(discardCard)
    }

    private fun findAllValidCaptureSubsets(piles: List<TablePile>, target: Int): List<List<TablePile>> {
        val results = mutableListOf<List<TablePile>>()
        val n = piles.size
        // Begränsa sökdjupet om många kort ligger på bordet för blixtsnabb AI
        val cappedPiles = piles.take(12)
        val limit = 1 shl cappedPiles.size
        for (mask in 1 until limit) {
            val subset = mutableListOf<TablePile>()
            for (i in cappedPiles.indices) {
                if ((mask and (1 shl i)) != 0) {
                    subset.add(cappedPiles[i])
                }
            }
            if (MulleEngine.canPartitionIntoTarget(subset.map { it.effectiveValue }, target)) {
                results.add(subset)
            }
        }
        return results
    }

    private fun evaluateCaptureSubset(subset: List<TablePile>, totalTablePiles: Int, botIndex: Int): Int {
        var score = subset.size * 5
        if (subset.size == totalTablePiles) score += 25 // Tabbe!
        if (subset.any { it.ownerIndex == botIndex }) score += 20 // Tar in eget bygge
        for (pile in subset) {
            for (c in pile.cards) {
                if (c.suit == Suit.SPADES && c.rank == Rank.TWO) score += 30
                if (c.suit == Suit.DIAMONDS && c.rank == Rank.TEN) score += 30
                if (c.rank == Rank.ACE) score += 15
                if (c.suit == Suit.SPADES) score += 8
            }
        }
        return score
    }
}
