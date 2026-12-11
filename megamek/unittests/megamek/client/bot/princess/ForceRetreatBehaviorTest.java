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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import megamek.client.bot.princess.UnitBehavior.BehaviorType;
import megamek.common.board.Coords;
import megamek.common.enums.ForcedWithdrawalOrder;
import megamek.common.game.Game;
import megamek.common.orders.UnitOrders;
import megamek.common.pathfinder.BoardClusterTracker;
import megamek.common.units.Entity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for what a force does once {@link ForceRetreatTracker} has judged that it is losing: every unit heads for one
 * edge, chosen away from the enemy, and leaves by it; a unit that cannot get there fights on; and a unit following the
 * player's orders keeps them.
 */
class ForceRetreatBehaviorTest {

    private static final int BOARD_WIDTH = 32;
    private static final int BOARD_HEIGHT = 17;

    private Princess princess;
    private ForceRetreatTracker forceRetreatTracker;
    private BoardClusterTracker clusterTracker;

    @BeforeEach
    void setUp() {
        princess = spy(new Princess("TestPrincess", UUID.randomUUID().toString(), 1));
        forceRetreatTracker = mock(ForceRetreatTracker.class);
        doReturn(forceRetreatTracker).when(princess).getForceRetreatTracker();
        clusterTracker = mock(BoardClusterTracker.class);
        doReturn(clusterTracker).when(princess).getClusterTracker();
        doReturn(true).when(princess).getForcedWithdrawal();
        when(clusterTracker.getDestinationCoords(any(Entity.class), any(CardinalEdge.class), anyBoolean()))
              .thenReturn(Set.of(new Coords(0, 0)));
    }

    private static Entity unit(int unitId, boolean isCrippled) {
        Game game = mock(Game.class);
        when(game.getAllEnemyEntities(any(Entity.class))).thenReturn(Collections.emptyIterator());
        Entity unit = mock(Entity.class);
        when(unit.getId()).thenReturn(unitId);
        when(unit.getDisplayName()).thenReturn("Wolverine WVR-6R #" + unitId);
        when(unit.isCrippled(true)).thenReturn(isCrippled);
        when(unit.getForcedWithdrawalOrder()).thenReturn(ForcedWithdrawalOrder.BOT_RULES);
        when(unit.getGame()).thenReturn(game);
        when(unit.getPosition()).thenReturn(new Coords(10, 8));
        when(unit.getUnitOrders()).thenReturn(UnitOrders.NONE);
        return unit;
    }

    private void forceRetreatsWest() {
        when(forceRetreatTracker.isRetreating()).thenReturn(true);
        when(forceRetreatTracker.getRetreatEdge()).thenReturn(CardinalEdge.WEST);
    }

    // region choosing the edge
    @Test
    void retreatsAwayFromAnEnemyOnTheOtherSide() {
        assertEquals(CardinalEdge.WEST, ForceRetreatTracker.chooseRetreatEdge(
              List.of(new Coords(5, 8), new Coords(6, 9)), List.of(new Coords(25, 8)), BOARD_WIDTH, BOARD_HEIGHT));
    }

    @Test
    void neverRetreatsTowardAnEnemyThatHasGotBehindIt() {
        // nearest edge is the west, but the enemy stands between the force and it
        CardinalEdge edge = ForceRetreatTracker.chooseRetreatEdge(List.of(new Coords(5, 8)),
              List.of(new Coords(2, 8)), BOARD_WIDTH, BOARD_HEIGHT);
        assertEquals(CardinalEdge.EAST, edge);
    }

    @Test
    void takesANearFlankWhenTheEnemyIsFurtherFromIt() {
        assertEquals(CardinalEdge.NORTH, ForceRetreatTracker.chooseRetreatEdge(List.of(new Coords(16, 3)),
              List.of(new Coords(16, 12)), BOARD_WIDTH, BOARD_HEIGHT));
    }

    @Test
    void takesTheNearestEdgeWhenNoEnemyIsInSight() {
        assertEquals(CardinalEdge.SOUTH, ForceRetreatTracker.chooseRetreatEdge(List.of(new Coords(16, 14)),
              List.of(), BOARD_WIDTH, BOARD_HEIGHT));
    }
    // endregion

    // region what the units do
    @Test
    void aHealthyUnitFallsBackTowardTheForcesEdge() {
        forceRetreatsWest();
        Entity healthy = unit(1, false);

        assertTrue(princess.isFallingBack(healthy));
        assertTrue(princess.wantsToFallBack(healthy));
        assertEquals(CardinalEdge.WEST, princess.getHomeEdge(healthy));
        assertEquals(BehaviorType.MoveToDestination,
              princess.getUnitBehaviorTracker().getBehaviorType(healthy, princess));
    }

    @Test
    void aCrippledUnitLeavesByTheForcesEdgeNotItsOwnNearest() {
        forceRetreatsWest();
        princess.getBehaviorSettings().setRetreatEdge(CardinalEdge.NEAREST);
        Entity crippled = unit(2, true);

        assertEquals(CardinalEdge.WEST, princess.getHomeEdge(crippled));
    }

    @Test
    void aUnitThatCannotReachTheEdgeFightsOn() {
        forceRetreatsWest();
        Entity trapped = unit(3, false);
        when(clusterTracker.getDestinationCoords(eq(trapped), any(CardinalEdge.class), anyBoolean()))
              .thenReturn(Collections.emptySet());

        assertEquals(BehaviorType.NoPathToDestination,
              princess.getUnitBehaviorTracker().getBehaviorType(trapped, princess));
        assertFalse(princess.isFallingBack(trapped));
        assertFalse(princess.wantsToFallBack(trapped));
    }

    @Test
    void aUnitFollowingThePlayersOrdersKeepsThem() {
        forceRetreatsWest();
        doReturn(true).when(princess).followsUnitOrders();
        Entity ordered = unit(4, false);
        when(ordered.getUnitOrders()).thenReturn(UnitOrders.NONE.withRoute(List.of(new Coords(20, 8))));

        assertFalse(princess.isFallingBack(ordered));
    }

    @Test
    void nothingChangesWhileTheForceFightsOn() {
        Entity healthy = unit(5, false);

        assertFalse(princess.isFallingBack(healthy));
        assertFalse(princess.wantsToFallBack(healthy));
    }
    // endregion
}
