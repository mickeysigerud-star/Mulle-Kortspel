package se.mulle.kortspel.engine

import se.mulle.kortspel.model.*

sealed class MoveAction {
    data class Capture(val handCard: Card, val selectedPileIds: List<String>) : MoveAction()
    data class Build(val handCard: Card, val selectedPileIds: List<String>, val targetValue: Int, val lockBuild: Boolean) : MoveAction()
    data class Discard(val handCard: Card) : MoveAction()
}

data class MoveResult(
    val success: Boolean,
    val error: String? = null,
    val newState: GameState? = null
)

object MulleEngine {

    fun createDoubleDeck(): List<Card> {
        val deck = mutableListOf<Card>()
        for (d in 0..1) {
            for (suit in Suit.entries) {
                for (rank in Rank.entries) {
                    deck.add(Card(suit = suit, rank = rank, deckIndex = d))
                }
            }
        }
        return deck.shuffled()
    }

    fun startNewMatch(
        playerNames: List<String>,
        botFlags: List<Boolean>,
        roomCode: String = "",
        isOnline: Boolean = false
    ): Pair<GameState, List<Card>> {
        val players = playerNames.mapIndexed { idx, name ->
            PlayerState(
                index = idx,
                name = name,
                isBot = botFlags.getOrElse(idx) { false },
                teamIndex = idx % 2
            )
        }
        val baseState = GameState(
            roomCode = roomCode,
            isOnline = isOnline,
            playerCount = players.size,
            players = players,
            dealerIndex = 0
        )
        return startNewRound(baseState)
    }

    fun startNewRound(state: GameState): Pair<GameState, List<Card>> {
        val deck = createDoubleDeck().toMutableList()
        val updatedPlayers = state.players.map {
            it.copy(
                hand = emptyList(),
                capturedCards = emptyList(),
                mulleCards = emptyList(),
                tabbar = 0
            )
        }.toMutableList()

        // Dela ut 4 kort i taget: 8 kort per spelare + 8 kort på bordet
        val tableCards = mutableListOf<Card>()
        repeat(2) {
            for (i in updatedPlayers.indices) {
                val dealt = deck.take(4)
                repeat(4) { deck.removeAt(0) }
                updatedPlayers[i] = updatedPlayers[i].copy(hand = updatedPlayers[i].hand + dealt)
            }
            val tableDealt = deck.take(4)
            repeat(4) { deck.removeAt(0) }
            tableCards.addAll(tableDealt)
        }

        val initialPiles = tableCards.map { TablePile(cards = listOf(it)) }
        val firstTurn = (state.dealerIndex + 1) % updatedPlayers.size

        val newState = state.copy(
            players = updatedPlayers,
            tablePiles = initialPiles,
            drawPileCount = deck.size,
            currentTurnIndex = firstTurn,
            lastCapturerIndex = null,
            statusMessage = "${updatedPlayers[firstTurn].name} börjar!",
            isBoatAnnounced = false,
            isRoundOver = false,
            lastRoundSummary = null
        )
        return Pair(newState, deck)
    }

    fun executeMove(
        state: GameState,
        remainingDeck: MutableList<Card>,
        playerIndex: Int,
        action: MoveAction
    ): MoveResult {
        if (state.isRoundOver || state.isMatchOver) {
            return MoveResult(false, "Omgången är redan slut.")
        }
        if (playerIndex != state.currentTurnIndex) {
            return MoveResult(false, "Det är inte din tur.")
        }

        val player = state.players[playerIndex]
        val activeOwnedBuild = state.tablePiles.find { it.ownerIndex == playerIndex }

        return when (action) {
            is MoveAction.Capture -> handleCapture(state, remainingDeck, player, action, activeOwnedBuild)
            is MoveAction.Build -> handleBuild(state, remainingDeck, player, action, activeOwnedBuild)
            is MoveAction.Discard -> handleDiscard(state, remainingDeck, player, action, activeOwnedBuild)
        }
    }

    private fun handleCapture(
        state: GameState,
        remainingDeck: MutableList<Card>,
        player: PlayerState,
        action: MoveAction.Capture,
        activeOwnedBuild: TablePile?
    ): MoveResult {
        val selectedPiles = state.tablePiles.filter { it.id in action.selectedPileIds }
        if (selectedPiles.isEmpty()) {
            return MoveResult(false, "Välj minst ett kort eller bygge på bordet att ta in.")
        }

        // Om spelaren har ett eget bygge måste det ingå eller tas in först om inga andra giltiga val görs
        val handCard = action.handCard
        val targetVal = handCard.handValue

        // Kontrollera Mulle: exakt ett enstaka kort med samma färg och valör
        val isMulle = selectedPiles.size == 1 &&
                selectedPiles.first().isSingleCard &&
                selectedPiles.first().cards.first().matchesExact(handCard)

        if (!isMulle) {
            // Validera att alla valda högar antingen har exakt värdet targetVal ELLER kan delas upp i disjunkta delmängder som summerar till targetVal
            if (!canPartitionIntoTarget(selectedPiles.map { it.effectiveValue }, targetVal)) {
                return MoveResult(false, "Valda kort på bordet stämmer inte med ${handCard.rank.label} (värde $targetVal).")
            }
        }

        val capturedFromTable = selectedPiles.flatMap { it.cards }
        val newTablePiles = state.tablePiles.filterNot { it.id in action.selectedPileIds }
        val isTabbe = newTablePiles.isEmpty() && (remainingDeck.isNotEmpty() || state.players.any { it.hand.size > 1 })

        val updatedPlayer = player.copy(
            hand = player.hand.filterNot { it.id == handCard.id },
            capturedCards = player.capturedCards + handCard + capturedFromTable,
            mulleCards = if (isMulle) player.mulleCards + handCard else player.mulleCards,
            tabbar = player.tabbar + if (isTabbe) 1 else 0
        )

        val msg = buildString {
            append("${player.name} tog in med $handCard")
            if (isMulle) append(" — MULLE (+${handCard.rank.baseValue}p)!")
            if (isTabbe) append(" — TABBE (+1p)!")
        }

        return advanceTurn(
            state = state.copy(
                players = state.players.map { if (it.index == player.index) updatedPlayer else it },
                tablePiles = newTablePiles,
                lastCapturerIndex = player.index,
                statusMessage = msg
            ),
            remainingDeck = remainingDeck
        )
    }

    private fun handleBuild(
        state: GameState,
        remainingDeck: MutableList<Card>,
        player: PlayerState,
        action: MoveAction.Build,
        activeOwnedBuild: TablePile?
    ): MoveResult {
        val selectedPiles = state.tablePiles.filter { it.id in action.selectedPileIds }
        if (selectedPiles.isEmpty()) {
            return MoveResult(false, "Välj kort på bordet att bygga med.")
        }

        if (selectedPiles.any { it.isLocked }) {
            return MoveResult(false, "Ett låst bygge ('Ligger') kan inte byggas om.")
        }

        if (activeOwnedBuild != null && selectedPiles.none { it.id == activeOwnedBuild.id }) {
            return MoveResult(false, "Du har redan ett pågående bygge på bordet.")
        }

        val handCard = action.handCard
        val targetVal = action.targetValue

        // Spelaren måste ha ett annat kort på handen med handValue == targetVal för att kunna ta in bygget senare
        val remainingHand = player.hand.filterNot { it.id == handCard.id }
        val hasMatchingCaptureCard = remainingHand.any { it.handValue == targetVal }
        if (!hasMatchingCaptureCard) {
            return MoveResult(false, "Du måste ha ett kort på handen med värde $targetVal för att få bygga till $targetVal.")
        }

        // Kontrollera om det är en paketering/låsning av ett befintligt bygge eller ett nytt bygge
        val allValues = selectedPiles.map { it.effectiveValue } + handCard.tableValue
        val isValidBuild = if (action.lockBuild) {
            // Låsning / Paketering: alla valda högar + handkortet har redan värdet targetVal (t.ex. 8 + 8 = Ligger 8)
            allValues.all { it == targetVal }
        } else {
            // Nytt bygge eller påbyggnad: summan av valda högar + handkortet == targetVal
            allValues.sum() == targetVal
        }

        if (!isValidBuild) {
            return MoveResult(false, "Korten bildar inte ett giltigt bygge för värde $targetVal.")
        }

        val combinedCards = selectedPiles.flatMap { it.cards } + handCard
        val newBuildPile = TablePile(
            cards = combinedCards,
            buildValue = targetVal,
            ownerIndex = player.index,
            isLocked = action.lockBuild || (selectedPiles.any { it.buildValue == targetVal } && handCard.tableValue == targetVal)
        )

        val newTablePiles = state.tablePiles.filterNot { it.id in action.selectedPileIds } + newBuildPile
        val updatedPlayer = player.copy(hand = remainingHand)
        val lockText = if (newBuildPile.isLocked) " (Ligger $targetVal)" else " ($targetVal)"

        return advanceTurn(
            state = state.copy(
                players = state.players.map { if (it.index == player.index) updatedPlayer else it },
                tablePiles = newTablePiles,
                statusMessage = "${player.name} byggde$lockText med $handCard"
            ),
            remainingDeck = remainingDeck
        )
    }

    private fun handleDiscard(
        state: GameState,
        remainingDeck: MutableList<Card>,
        player: PlayerState,
        action: MoveAction.Discard,
        activeOwnedBuild: TablePile?
    ): MoveResult {
        if (activeOwnedBuild != null) {
            return MoveResult(false, "Du har ett eget bygge (${activeOwnedBuild.buildValue}) på bordet och får inte saka ett kort.")
        }

        val handCard = action.handCard
        // Enligt svenska Mulle-regler: om ett löst kort på bordet är exakt likadant som det du lägger ut måste det tas som Mulle
        val exactMatchOnTable = state.tablePiles.find { it.isSingleCard && it.cards.first().matchesExact(handCard) }
        if (exactMatchOnTable != null) {
            return MoveResult(false, "Du måste ta Mulle på ${exactMatchOnTable.cards.first()}!")
        }

        val updatedPlayer = player.copy(hand = player.hand.filterNot { it.id == handCard.id })
        val newTablePiles = state.tablePiles + TablePile(cards = listOf(handCard))

        return advanceTurn(
            state = state.copy(
                players = state.players.map { if (it.index == player.index) updatedPlayer else it },
                tablePiles = newTablePiles,
                statusMessage = "${player.name} lade ut $handCard"
            ),
            remainingDeck = remainingDeck
        )
    }

    private fun advanceTurn(
        state: GameState,
        remainingDeck: MutableList<Card>
    ): MoveResult {
        val allHandsEmpty = state.players.all { it.hand.isEmpty() }

        if (allHandsEmpty) {
            if (remainingDeck.isNotEmpty()) {
                // Dela ut 8 nya kort per spelare (4 i taget)
                val updatedPlayers = state.players.toMutableList()
                val cardsPerDeal = updatedPlayers.size * 8
                val isBoat = remainingDeck.size <= cardsPerDeal * 2 && remainingDeck.size > cardsPerDeal

                repeat(2) {
                    for (i in updatedPlayers.indices) {
                        if (remainingDeck.size >= 4) {
                            val dealt = remainingDeck.take(4)
                            repeat(4) { remainingDeck.removeAt(0) }
                            updatedPlayers[i] = updatedPlayers[i].copy(hand = updatedPlayers[i].hand + dealt)
                        }
                    }
                }

                val nextTurn = (state.currentTurnIndex + 1) % updatedPlayers.size
                val boatMsg = if (isBoat) " — BÅT! (Näst sista given)" else ""
                return MoveResult(
                    success = true,
                    newState = state.copy(
                        players = updatedPlayers,
                        drawPileCount = remainingDeck.size,
                        currentTurnIndex = nextTurn,
                        isBoatAnnounced = state.isBoatAnnounced || isBoat,
                        statusMessage = "${state.statusMessage}$boatMsg"
                    )
                )
            } else {
                // Omgången är slut! Sista spelaren som tog in får resterande kort på bordet
                return finishRound(state)
            }
        }

        val nextTurn = (state.currentTurnIndex + 1) % state.players.size
        return MoveResult(
            success = true,
            newState = state.copy(currentTurnIndex = nextTurn)
        )
    }

    private fun finishRound(state: GameState): MoveResult {
        val leftoverCards = state.tablePiles.flatMap { it.cards }
        val capturerIdx = state.lastCapturerIndex ?: 0

        val finalPlayers = state.players.map { p ->
            if (p.index == capturerIdx) {
                p.copy(capturedCards = p.capturedCards + leftoverCards)
            } else p
        }

        // Räkna poäng per lag (Team 0 = spelare 0 & 2, Team 1 = spelare 1 & 3)
        val team0Players = finalPlayers.filter { it.teamIndex == 0 }
        val team1Players = finalPlayers.filter { it.teamIndex == 1 }

        val (t0RoundScore, t0Desc) = calculateTeamRoundScore(team0Players)
        val (t1RoundScore, t1Desc) = calculateTeamRoundScore(team1Players)

        val scoredPlayers = finalPlayers.map { p ->
            val add = if (p.teamIndex == 0) t0RoundScore else t1RoundScore
            p.copy(totalScore = p.totalScore + add)
        }

        val t0Total = scoredPlayers.first { it.teamIndex == 0 }.totalScore
        val t1Total = scoredPlayers.first { it.teamIndex == 1 }.totalScore

        val isMatchOver = t0Total >= state.targetScore || t1Total >= state.targetScore
        val winnerText = when {
            !isMatchOver -> ""
            t0Total > t1Total -> "${team0Players.joinToString(" & ") { it.name }} vann och gick in i Hundraklubben ($t0Total - $t1Total)!"
            t1Total > t0Total -> "${team1Players.joinToString(" & ") { it.name }} vann och gick in i Hundraklubben ($t1Total - $t0Total)!"
            else -> "Oavgjort på mållinjen ($t0Total - $t1Total)! Spela en avgörande runda!"
        }

        return MoveResult(
            success = true,
            newState = state.copy(
                players = scoredPlayers,
                tablePiles = emptyList(),
                isRoundOver = true,
                isMatchOver = isMatchOver && t0Total != t1Total,
                winnerText = winnerText,
                lastRoundSummary = RoundSummary(
                    team0Score = t0RoundScore,
                    team1Score = t1RoundScore,
                    team0Details = t0Desc,
                    team1Details = t1Desc
                ),
                statusMessage = "Omgången är slut!"
            )
        )
    }

    private fun calculateTeamRoundScore(teamPlayers: List<PlayerState>): Pair<Int, String> {
        val allCards = teamPlayers.flatMap { it.capturedCards }
        val allMulles = teamPlayers.flatMap { it.mulleCards }
        val totalTabbar = teamPlayers.sumOf { it.tabbar }

        val spadesCount = allCards.count { it.suit == Suit.SPADES } // 1p per spader
        val acesCount = allCards.count { it.rank == Rank.ACE } // 1p per ess
        val lillanCount = allCards.count { it.suit == Suit.SPADES && it.rank == Rank.TWO } // +1p extra (totalt 2p med spader)
        val storanCount = allCards.count { it.suit == Suit.DIAMONDS && it.rank == Rank.TEN } // 2p per Ruter 10
        val mullePoints = allMulles.sumOf { it.rank.baseValue }

        val total = spadesCount + acesCount + lillanCount + (storanCount * 2) + totalTabbar + mullePoints
        val details = "Spader: $spadesCount | Ess: $acesCount | Lillan: ${lillanCount}x | Storan: ${storanCount * 2}p | Tabbar: $totalTabbar | Mullar: ${mullePoints}p"
        return Pair(total, details)
    }

    // Kontrollerar om en lista med bordsvärden kan delas upp i delmängder som vardera summerar till target
    fun canPartitionIntoTarget(values: List<Int>, target: Int): Boolean {
        if (values.isEmpty()) return false
        val totalSum = values.sum()
        if (totalSum % target != 0) return false
        val subsetsNeeded = totalSum / target
        val sorted = values.sortedDescending()
        if (sorted.first() > target) return false

        val buckets = IntArray(subsetsNeeded)
        fun backtrack(index: Int): Boolean {
            if (index == sorted.size) return true
            val v = sorted[index]
            for (i in 0 until subsetsNeeded) {
                if (buckets[i] + v <= target) {
                    buckets[i] += v
                    if (backtrack(index + 1)) return true
                    buckets[i] -= v
                }
                if (buckets[i] == 0) break
            }
            return false
        }
        return backtrack(0)
    }
}
