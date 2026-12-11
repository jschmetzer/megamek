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

import java.util.ArrayDeque;
import java.util.Deque;

import megamek.common.Player;
import megamek.common.game.Game;
import megamek.common.units.EjectedCrew;
import megamek.common.units.Entity;
import megamek.logging.MMLogger;

/**
 * Decides when a bot's whole force is losing the battle and should leave the field, for a bot with
 * {@link BehaviorSettings#isRetreatWhenLosing()} on. CASPAR inherits it through Princess.
 *
 * <p>This is a separate matter from Forced Withdrawal ({@link ForcedWithdrawalTracker}), which takes single crippled
 * units off the field however the battle is going.</p>
 *
 * <p>At the end of each turn the force compares the strength (Battle Value) its side has left with what it started
 * with and with the enemies it can see. It retreats after {@value #BAD_TURNS_TO_RETREAT} turns in a row in which it
 * has lost a lot, is well behind and is not gaining ground, or at once when it is nearly wiped out. Being outnumbered
 * is not enough: a force has to have been hurt. Bravery raises the losses it accepts and Self-Preservation lowers
 * them.</p>
 *
 * <p><b>The decision is only logged for now.</b> Nothing acts on {@link #isRetreating()} yet.</p>
 */
public class ForceRetreatTracker {
    private static final MMLogger LOGGER = MMLogger.create(ForceRetreatTracker.class);

    /** The share of its starting strength, in percent, a force of average temper loses before it thinks of leaving. */
    static final double LOSSES_TO_RETREAT_PERCENT = 35;
    /** The losses, in percent, at which a force of average temper leaves without waiting for another bad turn. */
    static final double LOSSES_TO_RETREAT_AT_ONCE_PERCENT = 75;
    /** How many percentage points of losses one step of Bravery or Self-Preservation is worth. */
    static final double LOSSES_PERCENT_PER_BEHAVIOR_STEP = 3;
    /** At or below this share of the enemy's strength the force is well behind. */
    static final double WELL_BEHIND_RATIO = 0.6;
    /** At or below this share of the enemy's strength a nearly wiped out force is hopelessly behind. */
    static final double HOPELESS_RATIO = 0.5;
    /** How many bad turns in a row it takes. */
    static final int BAD_TURNS_TO_RETREAT = 2;
    /** How many turns back the force looks to see whether it is gaining ground. */
    static final int TREND_TURNS = 3;

    private static final int AVERAGE_BEHAVIOR_INDEX = 5;

    /**
     * The strength of both sides at one moment.
     *
     * @param ownStarting  what the bot's side brought to the battle, reinforcements still to come included
     * @param ownRemaining what it has left of that
     * @param enemyVisible what is left of the enemies the bot can see
     */
    record ForceStrength(int ownStarting, int ownRemaining, int enemyVisible) {

        double lossesPercent() {
            return (100.0 * (ownStarting - ownRemaining)) / ownStarting;
        }

        double ratioToEnemy() {
            return (double) ownRemaining / enemyVisible;
        }

        boolean isComparable() {
            return (ownStarting > 0) && (enemyVisible > 0);
        }
    }

    private final Princess owner;

    private final Deque<Double> recentRatios = new ArrayDeque<>();
    private boolean hasAssessed = false;
    private int badTurnsInARow = 0;
    private boolean isRetreating = false;

    /**
     * @param owner the bot whose force this tracks
     */
    ForceRetreatTracker(Princess owner) {
        this.owner = owner;
    }

    /**
     * @return {@code true} once the force has judged that it is losing and should leave. It stays {@code true} for the
     *       rest of the game, so a force does not turn back and forth.
     */
    public boolean isRetreating() {
        return isRetreating;
    }

    /** Forgets everything about the battle, when a game ends and the players return to the lobby. */
    void forget() {
        recentRatios.clear();
        hasAssessed = false;
        badTurnsInARow = 0;
        isRetreating = false;
    }

    /**
     * Judges how the battle is going, at the end of a turn. Does nothing for a force that is already leaving or has
     * orders that come first: to cross or flee the map, or to hold its position.
     */
    void assessEndOfTurn() {
        BehaviorSettings settings = owner.getBehaviorSettings();
        if (!settings.isRetreatWhenLosing() || isRetreating) {
            return;
        }
        if (settings.shouldAutoFlee() || owner.getFallBack() || owner.getHoldPosition()) {
            LOGGER.debug("[ForceRetreat] {} has orders that come first; not judging the battle", owner.getName());
            return;
        }
        assess(currentStrength(), owner.getGame().getCurrentRound());
    }

    /**
     * Judges one turn.
     *
     * @param strength the strength of both sides at the end of the turn
     * @param round    the round that is ending
     */
    void assess(ForceStrength strength, int round) {
        if (isRetreating) {
            return;
        }
        // What the bot remembers is not in a save, so a force reloaded in mid-battle would wait out its bad turns again
        boolean isReloadedMidBattle = !hasAssessed && (round > 1);
        hasAssessed = true;
        if (!strength.isComparable()) {
            badTurnsInARow = 0;
            recentRatios.clear();
            return;
        }

        boolean isGainingGround = isGainingGround(strength.ratioToEnemy());
        boolean isBadTurn = (strength.lossesPercent() >= acceptedLosses(LOSSES_TO_RETREAT_PERCENT))
              && (strength.ratioToEnemy() <= WELL_BEHIND_RATIO)
              && !isGainingGround;
        boolean isHopeless = (strength.lossesPercent() >= acceptedLosses(LOSSES_TO_RETREAT_AT_ONCE_PERCENT))
              && (strength.ratioToEnemy() <= HOPELESS_RATIO);
        badTurnsInARow = isBadTurn ? (badTurnsInARow + 1) : 0;
        isRetreating = isHopeless
              || (badTurnsInARow >= BAD_TURNS_TO_RETREAT)
              || (isBadTurn && isReloadedMidBattle);

        LOGGER.info("[ForceRetreat] {} round {}: {}% lost, {} of the enemy's strength ({} against {}), gaining "
                    + "ground: {}, bad turns: {}, hopeless: {}",
              owner.getName(), round, Math.round(strength.lossesPercent()),
              String.format("%.2f", strength.ratioToEnemy()), strength.ownRemaining(), strength.enemyVisible(),
              isGainingGround, badTurnsInARow, isHopeless);
        if (isRetreating) {
            LOGGER.info("[ForceRetreat] {} WOULD RETREAT in round {}", owner.getName(), round);
        }
    }

    /**
     * Notes how the force compares with the enemy now and returns whether that is better than up to
     * {@link #TREND_TURNS} turns ago.
     */
    private boolean isGainingGround(double ratioToEnemy) {
        boolean isGainingGround = !recentRatios.isEmpty() && (ratioToEnemy > recentRatios.getFirst());
        recentRatios.addLast(ratioToEnemy);
        if (recentRatios.size() > TREND_TURNS) {
            recentRatios.removeFirst();
        }
        return isGainingGround;
    }

    /**
     * @return the given losses, in percent, moved up by the bot's Bravery and down by its Self-Preservation
     */
    private double acceptedLosses(double averageLossesPercent) {
        BehaviorSettings settings = owner.getBehaviorSettings();
        int boldness = (settings.getBraveryIndex() - AVERAGE_BEHAVIOR_INDEX)
              - (settings.getSelfPreservationIndex() - AVERAGE_BEHAVIOR_INDEX);
        return averageLossesPercent + (boldness * LOSSES_PERCENT_PER_BEHAVIOR_STEP);
    }

    /**
     * @return the strength of the bot's whole side, allies included, and of the enemies on the field that the bot can
     *       see
     */
    ForceStrength currentStrength() {
        Game game = owner.getGame();
        Player localPlayer = owner.getLocalPlayer();
        int ownStarting = 0;
        int ownRemaining = 0;
        int enemyVisible = 0;
        for (Entity unit : game.getEntitiesVector()) {
            if (unit instanceof EjectedCrew) {
                continue;
            }
            int remaining = unit.countForStrengthSum() ? unit.calculateBattleValue() : 0;
            if (!unit.getOwner().isEnemyOf(localPlayer)) {
                ownStarting += Math.max(0, unit.getInitialBV());
                ownRemaining += remaining;
            } else if (unit.isDeployed() && !unit.isHidden() && !unit.isSensorReturn(localPlayer)) {
                enemyVisible += remaining;
            }
        }
        for (Entity unit : game.getOutOfGameEntitiesVector()) {
            if (!(unit instanceof EjectedCrew) && !unit.getOwner().isEnemyOf(localPlayer)) {
                ownStarting += Math.max(0, unit.getInitialBV());
            }
        }
        return new ForceStrength(ownStarting, ownRemaining, enemyVisible);
    }
}
