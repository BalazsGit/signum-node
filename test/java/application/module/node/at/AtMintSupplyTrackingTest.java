package application.module.node.at;

import application.module.node.Constants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the AT mint supply-tracking predicate
 * ({@link AtMachineState#mintsExceedMaxSupply()} / {@code addMint}) — the exact check that both the
 * block-forge loop's "leave the AT out" {@code continue} ({@code AtController#getCurrentBlockATs})
 * and the HARDENING-gated validation {@code checkMints} evaluate.
 *
 * <p>{@code mintAsset} aborts a single mint that would push an asset over
 * {@link Constants#MAX_ASSET_QUANTITY_QNT}, so the predicate only ever fires when an AT mints the same
 * asset several times in one run whose combined total crosses the cap (the per-mint circulating supply
 * read does not include earlier in-run mints). These tests cover that accumulation, the exactly-at-cap
 * boundary, and per-asset isolation.
 */
class AtMintSupplyTrackingTest {

    /** Arbitrary asset id; the predicate tracks supply per asset id. */
    private static final long ASSET_ID = 42L;
    /** The hard cap {@link Constants#MAX_ASSET_QUANTITY_QNT} (10^17), reused for the arithmetic. */
    private static final long CAP = Constants.MAX_ASSET_QUANTITY_QNT;

    @BeforeEach
    void setUp() {
        AtTestHelper.setupMocks();
    }

    @AfterEach
    void tearDown() {
        AtTestHelper.closeStatics();
    }

    private AT at() {
        AtTestHelper.clearAddedAts();
        AtTestHelper.addHelloWorldAT();
        ATProcessingContext ctx = AtTestHelper.getTestContext();
        List<Long> ids = AT.getOrderedATs(ctx);
        return AT.getAT(ctx, ids.get(0));
    }

    @Test
    void singleMintWithinCap_doesNotExceed() {
        AT at = at();
        at.addMint(ASSET_ID, 0L, CAP / 2);
        assertFalse(at.mintsExceedMaxSupply(), "a single mint under the cap must not exceed");
    }

    @Test
    void multipleMintsOfSameAsset_accumulatePastCap() {
        AT at = at();
        // Same circulating supply (read once per run); the minted quantity accumulates across in-run mints.
        at.addMint(ASSET_ID, CAP / 2, CAP / 2); // supplyBefore + minted == cap -> not strictly greater
        assertFalse(at.mintsExceedMaxSupply(), "exactly at the cap is still allowed");
        at.addMint(ASSET_ID, CAP / 2, 1);       // cap + 1 -> exceeds
        assertTrue(at.mintsExceedMaxSupply(), "combined in-run mints crossing the cap must exceed");
    }

    @Test
    void mintsOfDifferentAssets_areTrackedSeparately() {
        AT at = at();
        at.addMint(1L, 0L, CAP / 2);
        at.addMint(2L, 0L, CAP / 2);
        assertFalse(at.mintsExceedMaxSupply(), "per-asset supply is checked, not the cross-asset total");
    }
}
