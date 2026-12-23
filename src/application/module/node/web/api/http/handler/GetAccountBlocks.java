package application.module.node.web.api.http.handler;

import application.module.node.Account;
import application.module.node.Block;
import application.module.node.Blockchain;
import application.module.node.SignumException;
import application.module.node.props.PropertyService;
import application.module.node.props.Props;
import application.module.node.web.api.http.common.LegacyDocTag;
import application.module.node.web.api.http.common.ParameterParser;
import application.module.node.web.api.http.common.Parameters;
import application.module.node.services.BlockService;
import application.module.node.services.ParameterService;
import application.module.node.web.api.http.ApiServlet;
import application.module.node.web.api.http.common.BlockPage;
import application.module.node.web.api.http.common.JSONData;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import jakarta.servlet.http.HttpServletRequest;

import static application.module.node.web.api.http.common.Parameters.*;
import static application.module.node.web.api.http.common.ResultFields.BLOCKS_RESPONSE;
import static application.module.node.web.api.http.common.ResultFields.NEXT_INDEX_RESPONSE;

public final class GetAccountBlocks extends ApiServlet.JsonRequestHandler {

    private final Blockchain blockchain;
    private final ParameterService parameterService;
    private final BlockService blockService;
    private final PropertyService propertyService;
    private final int maxTransactions;

    public GetAccountBlocks(Blockchain blockchain, ParameterService parameterService, BlockService blockService,
            PropertyService propertyService) {
        super(new LegacyDocTag[] { LegacyDocTag.ACCOUNTS }, ACCOUNT_PARAMETER, TIMESTAMP_PARAMETER,
                FIRST_INDEX_PARAMETER, LAST_INDEX_PARAMETER, INCLUDE_TRANSACTIONS_PARAMETER);
        this.blockchain = blockchain;
        this.parameterService = parameterService;
        this.blockService = blockService;
        this.propertyService = propertyService;
        this.maxTransactions = BlockPage.budget(propertyService.getInt(Props.API_BLOCKS_MAX_TRANSACTIONS));
    }

    @Override
    protected JsonElement processRequest(HttpServletRequest req) throws SignumException {

        Account account = parameterService.getAccount(req);
        int timestamp = ParameterParser.getTimestamp(req);
        int firstIndex = ParameterParser.getFirstIndex(req);
        int lastIndex = ParameterParser.getLastIndex(req);

        boolean includeTransactions = Parameters.isTrue(req.getParameter(INCLUDE_TRANSACTIONS_PARAMETER));

        BlockPage page = BlockPage.of(blockchain.getBlocks(account, timestamp, firstIndex, lastIndex).getCollection(),
                firstIndex, lastIndex, maxTransactions);
        int currentHeight = blockchain.getHeight();
        JsonArray blocks = new JsonArray();
        for (Block block : page.blocks()) {
            blocks.add(JSONData.block(block, includeTransactions, currentHeight,
                    blockService.getBlockReward(block), blockService.getScoopNum(block), propertyService));
        }

        JsonObject response = new JsonObject();
        response.add(BLOCKS_RESPONSE, blocks);
        page.nextIndex().ifPresent(nextIndex -> response.addProperty(NEXT_INDEX_RESPONSE, nextIndex));

        return response;
    }

}
