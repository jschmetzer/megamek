/*
 * Copyright (C) 2026 The MegaMek Team. All Rights Reserved.
 *
 * This file is part of MegaMek.
 *
 * MegaMek is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License (GPL),
 * version 3 or (at your option) any later version,
 * as published by the Free Software Foundation.
 *
 * MegaMek is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * A copy of the GPL should have been included with this project;
 * if not, see <https://www.gnu.org/licenses/>.
 *
 * NOTICE: The MegaMek organization is a non-profit group of volunteers
 * creating free software for the BattleTech community.
 *
 * MechWarrior, BattleMech, `Mech and AeroTech are registered trademarks
 * of The Topps Company, Inc. All Rights Reserved.
 *
 * Catalyst Game Labs and the Catalyst Game Labs logo are trademarks of
 * InMediaRes Productions, LLC.
 *
 * MechWarrior Copyright Microsoft Corporation. MegaMek was created under
 * Microsoft's "Game Content Usage Rules"
 * <https://www.xbox.com/en-US/developers/rules> and it is not endorsed by or
 * affiliated with Microsoft.
 */
package megamek.client.bot.princess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import java.util.Vector;

import megamek.client.bot.princess.ForceRetreatTracker.ForceStrength;
import megamek.common.Player;
import megamek.common.board.Board;
import megamek.common.game.Game;
import megamek.common.units.EjectedCrew;
import megamek.common.units.Entity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Tests for {@link ForceRetreatTracker}: when a force judges that it is losing, and whose strength it counts.
 */
class ForceRetreatTrackerTest {

    private static final int FIRST_ROUND = 1;

    private Princess princess;
    private BehaviorSettings settings;
    private ForceRetreatTracker tracker;

    @BeforeEach
    void setUp() {
        princess = spy(new Princess("TestPrincess", UUID.randomUUID().toString(), 1));
        settings = new BehaviorSettings();
        settings.setRetreatWhenLosing(true);
        doReturn(settings).when(princess).getBehaviorSettings();
        tracker = new ForceRetreatTracker(princess);
    }

    /** Strengths in percent of one side's starting strength, so a lance of four equal units loses 25 with each. */
    private void assess(int round, int ownRemaining, int enemyRemaining) {
        tracker.assess(new ForceStrength(100, ownRemaining, enemyRemaining), round);
    }

    @ParameterizedTest(name = "{0}% left against {1}%: after one turn {2}, after two {3}")
    @CsvSource({
          "75, 100, false, false", // one unit down: too few losses
          "50, 75, false, false",  // two down for one: still in the fight
          "50, 100, false, true",  // two down for none: leaves after a second bad turn
          "25, 75, true, true",    // three down for one: leaves at once
          "65, 110, false, true",  // exactly the losses it accepts
          "66, 200, false, false", // badly outnumbered, but has hardly been hurt
          "25, 30, false, false"   // nearly wiped out, and so is the enemy
    })
    void aForceRetreatsWhenItIsLosing(int ownRemaining, int enemyRemaining, boolean afterOneTurn,
          boolean afterTwoTurns) {
        assess(FIRST_ROUND, ownRemaining, enemyRemaining);
        assertEquals(afterOneTurn, tracker.isRetreating());

        assess(FIRST_ROUND + 1, ownRemaining, enemyRemaining);
        assertEquals(afterTwoTurns, tracker.isRetreating());
    }

    @Test
    void badTurnsMustBeInARow() {
        assess(1, 50, 100);
        assess(2, 50, 75);
        assess(3, 45, 100);

        assertFalse(tracker.isRetreating());
    }

    @Test
    void aForceThatIsGainingGroundFightsOn() {
        assess(1, 60, 150);
        assess(2, 55, 120);
        assess(3, 55, 100);

        assertFalse(tracker.isRetreating());
    }

    @Test
    void theDecisionSticks() {
        assess(1, 50, 100);
        assess(2, 50, 100);
        assess(3, 50, 10);

        assertTrue(tracker.isRetreating());
    }

    @Test
    void aForceThatSeesNoEnemyDoesNotRetreat() {
        assess(1, 10, 0);
        assess(2, 10, 0);

        assertFalse(tracker.isRetreating());
    }

    @Test
    void aForceWithNoStartingStrengthDoesNotRetreat() {
        tracker.assess(new ForceStrength(0, 0, 100), 1);
        tracker.assess(new ForceStrength(0, 0, 100), 2);

        assertFalse(tracker.isRetreating());
    }

    @Test
    void aBraveForceAcceptsMoreLosses() {
        settings.setBraveryIndex(10);
        assess(1, 55, 110);
        assess(2, 55, 110);
        assertFalse(tracker.isRetreating(), "45% lost is within the 50% a fully brave force accepts");

        assess(3, 50, 110);
        assess(4, 50, 110);
        assertTrue(tracker.isRetreating());
    }

    @Test
    void aCautiousForceAcceptsFewerLosses() {
        settings.setSelfPreservationIndex(10);
        assess(1, 80, 160);
        assess(2, 80, 160);

        assertTrue(tracker.isRetreating());
    }

    @Test
    void aForceReloadedMidBattleDoesNotWaitForASecondBadTurn() {
        assess(8, 50, 100);

        assertTrue(tracker.isRetreating());
    }

    @Test
    void aNewGameStartsWithoutTheOldDecision() {
        assess(1, 25, 100);
        tracker.forget();

        assertFalse(tracker.isRetreating());
    }

    // region whose strength counts
    private final Player me = player(1, 1);
    private final Player ally = player(2, 1);
    private final Player enemy = player(3, 2);

    private static Player player(int playerId, int team) {
        Player player = new Player(playerId, "Player " + playerId);
        player.setTeam(team);
        return player;
    }

    private static Entity unit(Player owner, int startingStrength, int remainingStrength, boolean isDeployed) {
        Entity unit = mock(Entity.class);
        when(unit.getOwner()).thenReturn(owner);
        when(unit.getInitialBV()).thenReturn(startingStrength);
        when(unit.calculateBattleValue()).thenReturn(remainingStrength);
        when(unit.countForStrengthSum()).thenReturn(true);
        when(unit.isDeployed()).thenReturn(isDeployed);
        return unit;
    }

    private void playWith(List<Entity> unitsInGame, List<Entity> unitsOutOfGame) {
        Game game = mock(Game.class);
        Board board = mock(Board.class);
        when(board.getWidth()).thenReturn(32);
        when(board.getHeight()).thenReturn(17);
        when(game.getBoard()).thenReturn(board);
        when(game.getEntitiesVector()).thenReturn(unitsInGame);
        when(game.getOutOfGameEntitiesVector()).thenReturn(new Vector<>(unitsOutOfGame));
        when(game.getCurrentRound()).thenReturn(FIRST_ROUND);
        doReturn(game).when(princess).getGame();
        doReturn(me).when(princess).getLocalPlayer();
    }

    @Test
    void theWholeSideIsCountedIncludingLossesAndReinforcements() {
        Entity reinforcement = unit(ally, 300, 300, false);
        Entity lostUnit = unit(me, 1000, 0, true);
        playWith(List.of(unit(me, 1000, 600, true), reinforcement, unit(enemy, 1000, 900, true)),
              List.of(lostUnit));

        assertEquals(new ForceStrength(2300, 900, 900), tracker.currentStrength());
    }

    @Test
    void enemiesTheBotShouldNotKnowAboutAreNotCounted() {
        Entity hiddenEnemy = unit(enemy, 1000, 1000, true);
        when(hiddenEnemy.isHidden()).thenReturn(true);
        Entity sensorReturn = unit(enemy, 1000, 1000, true);
        when(sensorReturn.isSensorReturn(me)).thenReturn(true);
        playWith(List.of(unit(me, 1000, 1000, true), unit(enemy, 1000, 1000, false), hiddenEnemy, sensorReturn),
              List.of());

        assertEquals(new ForceStrength(1000, 1000, 0), tracker.currentStrength());
    }

    @Test
    void ejectedCrewsAndWrecksAreNoStrength() {
        EjectedCrew crew = mock(EjectedCrew.class);
        when(crew.getOwner()).thenReturn(me);
        when(crew.getInitialBV()).thenReturn(50);
        when(crew.calculateBattleValue()).thenReturn(50);
        when(crew.countForStrengthSum()).thenReturn(true);
        Entity wreck = unit(me, 1000, 400, true);
        when(wreck.countForStrengthSum()).thenReturn(false);
        playWith(List.of(crew, wreck), List.of());

        assertEquals(new ForceStrength(1000, 0, 0), tracker.currentStrength());
    }
    // endregion

    // region when the bot is asked at all
    private void playALostBattle() {
        playWith(List.of(unit(me, 1000, 100, true), unit(enemy, 1000, 1000, true)), List.of());
    }

    @Test
    void theEndOfATurnDecides() {
        playALostBattle();
        tracker.assessEndOfTurn();

        assertTrue(tracker.isRetreating());
    }

    @Test
    void aBotWithTheSettingOffNeverRetreats() {
        settings.setRetreatWhenLosing(false);
        playALostBattle();
        tracker.assessEndOfTurn();

        assertFalse(tracker.isRetreating());
    }

    @Test
    void aForceCrossingTheMapKeepsToItsMission() {
        settings.setAutoFlee(true);
        playALostBattle();
        tracker.assessEndOfTurn();

        assertFalse(tracker.isRetreating());
    }

    @Test
    void aBotOrderedToHoldPositionHolds() {
        princess.setHoldPosition(true);
        playALostBattle();
        tracker.assessEndOfTurn();

        assertFalse(tracker.isRetreating());
    }
    // endregion

    @Test
    void reportsTheDecisionOnlyOnTheTurnItIsMade() {
        assertFalse(tracker.assess(new ForceStrength(100, 50, 100), FIRST_ROUND));
        assertTrue(tracker.assess(new ForceStrength(100, 50, 100), FIRST_ROUND + 1));
        assertFalse(tracker.assess(new ForceStrength(100, 40, 100), FIRST_ROUND + 2));
    }
}
