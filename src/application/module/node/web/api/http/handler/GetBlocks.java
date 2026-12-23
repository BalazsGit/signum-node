package application.module.node.web.api.http.handler;

import application.module.node.Block;
import application.module.node.Blockchain;
import application.module.node.web.api.http.common.BlockPage;
import application.module.node.web.api.http.common.LegacyDocTag;
import application.module.node.web.api.http.common.ParameterParser;
import application.module.node.web.api.http.common.Parameters;
import application.module.node.props.Props;
import application.module.node.props.PropertyService;
import application.module.node.services.BlockService;

import application.module.node.web.api.http.ApiServlet;
import application.module.node.web.api.http.common.JSONData;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import jakarta.servlet.http.HttpServletRequest;

import static application.module.node.web.api.http.common.Parameters.*;
import static application.module.node.web.api.http.common.ResultFields.NEXT_INDEX_RESPONSE;

public final class GetBlocks extends ApiServlet.JsonRequestHandler {

    private static final int MAX_BLOCKS_PER_REQUEST = 100;

    private final Blockchain blockchain;
    private final BlockService blockService;
    private final PropertyService propertyService;
    private final int maxTransactions;

    public GetBlocks(Blockchain blockchain, BlockService blockService, PropertyService propertyService) {
        super(new LegacyDocTag[] { LegacyDocTag.BLOCKS }, FIRST_INDEX_PARAMETER, LAST_INDEX_PARAMETER,
                INCLUDE_TRANSACTIONS_PARAMETER);
        this.blockchain = blockchain;
        this.blockService = blockService;
        this.propertyService = propertyService;
        this.maxTransactions = BlockPage.budget(propertyService.getInt(Props.API_BLOCKS_MAX_TRANSACTIONS));
    }

    @Override
    protected JsonElement processRequest(HttpServletRequest req) {

        int firstIndex = ParameterParser.getFirstIndex(req);
        int lastIndex = ParameterParser.getLastIndex(req);
        if (lastIndex < 0 || lastIndex - firstIndex > MAX_BLOCKS_PER_REQUEST - 1) {
            lastIndex = firstIndex + MAX_BLOCKS_PER_REQUEST - 1;
        }

        boolean includeTransactions = Parameters.isTrue(req.getParameter(Parameters.INCLUDE_TRANSACTIONS_PARAMETER));

        BlockPage page = BlockPage.of(blockchain.getBlocks(firstIndex, lastIndex), firstIndex, lastIndex, maxTransactions);
        int currentHeight = blockchain.getHeight();
        JsonArray blocksArray = new JsonArray();
        for (Block block : page.blocks()) {
            blocksArray.add(JSONData.block(block, includeTransactions, currentHeight,
                    blockService.getBlockReward(block), blockService.getScoopNum(block), propertyService));
        }

        JsonObject response = new JsonObject();
        response.add("blocks", blocksArray);
        page.nextIndex().ifPresent(nextIndex -> response.addProperty(NEXT_INDEX_RESPONSE, nextIndex));

        return response;
    }
}
