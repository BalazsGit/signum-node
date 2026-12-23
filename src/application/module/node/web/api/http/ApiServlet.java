package application.module.node.web.api.http;

import application.module.logging.context.NodeLoggers;
import application.module.node.*;
import application.module.node.assetexchange.AssetExchange;
import application.module.node.deeplink.DeeplinkQRCodeGenerator;
import application.module.node.feesuggestions.FeeSuggestionCalculator;
import application.module.node.props.PropertyService;
import application.module.node.props.Props;
import application.module.node.db.store.ATStore;
import application.module.node.services.*;
import application.module.node.util.JSON;
import application.module.node.util.Subnet;
import application.module.node.web.server.WebServerContext;
import application.module.node.web.api.http.handler.*;
import application.module.node.fluxcapacitor.FluxCapacitor;
import application.module.node.web.api.http.common.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.eclipse.jetty.http.HttpStatus;
import org.apache.logging.log4j.Logger;
import signum.net.NetworkParameters;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.Writer;
import java.net.InetAddress;
import java.util.*;

import static application.module.node.web.api.http.common.JSONResponses.*;

public final class ApiServlet extends HttpServlet {

    private final Logger logger;

    private final Set<Subnet> allowedBotHosts;
    private final boolean acceptSurplusParams;
    private final WebServerContext context;

    public ApiServlet(WebServerContext context, Set<Subnet> allowedBotHosts) {

        this.context = context;
        this.logger = context.loggers().forClass(ApiServlet.class);
        this.allowedBotHosts = allowedBotHosts;

        this.enforcePost = context.getPropertyService().getBoolean(Props.API_SERVER_ENFORCE_POST);
        this.allowedOrigins = context.getPropertyService().getString(Props.API_ALLOWED_ORIGINS);
        this.acceptSurplusParams = context.getPropertyService().getBoolean(Props.API_ACCEPT_SURPLUS_PARAMS);

        apiRequestHandlers = mapRequestHandlers();
        logWeakAdminKeys(context.getPropertyService());
    }

    /** Names weak entries of {@code API.adminKeyList} once at startup, by position, never the key itself. */
    private void logWeakAdminKeys(PropertyService propertyService) {
        for (AdminKeys.Weakness weakness : AdminKeys.describeWeaknesses(
                propertyService.getStringList(Props.API_ADMIN_KEY_LIST))) {
            if (weakness.severity() == AdminKeys.Severity.ERROR) {
                logger.error(weakness.message());
            } else {
                logger.warn(weakness.message());
            }
        }
    }

    /**
     * Exposes this servlet's node-scoped logger facade (P3-B3) so sibling web
     * components (e.g. {@link LegacyDocsServlet}) created alongside this servlet
     * bind to the same node's isolated LoggerContext.
     *
     * @return the node's logger facade
     */
    public NodeLoggers loggers() {
        return context.loggers();
    }

    private Map<String, HttpRequestHandler> mapRequestHandlers() {
        final Map<String, HttpRequestHandler> map = new HashMap<>();

        TransactionProcessor transactionProcessor = context.getTransactionProcessor();
        TransactionService transactionService = context.getTransactionService();
        Blockchain blockchain = context.getBlockchain();
        BlockchainProcessor blockchainProcessor = context.getBlockchainProcessor();
        AccountService accountService = context.getAccountService();
        ParameterService parameterService = context.getParameterService();
        PropertyService propertyService = context.getPropertyService();
        AssetExchange assetExchange = context.getAssetExchange();
        APITransactionManager apiTransactionManager = context.getApiTransactionManager();
        TimeService timeService = context.getTimeService();
        Generator generator = context.getGenerator();
        BlockService blockService = context.getBlockService();
        AliasService aliasService = context.getAliasService();
        EscrowService escrowService = context.getEscrowService();
        SubscriptionService subscriptionService = context.getSubscriptionService();
        ATService atService = context.getATService();
        EconomicClustering economicClustering = context.getEconomicClustering();
        DGSGoodsStoreService digitalGoodsStoreService = context.getDigitalGoodsStoreService();
        IndirectIncomingService indirectIncomingService = context.getIndirectIncomingService();
        FeeSuggestionCalculator feeSuggestionCalculator = context.getFeeSuggestionCalculator();
        DeeplinkQRCodeGenerator deeplinkQRCodeGenerator = context.getDeepLinkQRCodeGenerator();
        FluxCapacitor fluxCapacitor = context.getFluxCapacitor();
        ATStore atStore = context.getStores().getAtStore();

        map.put("broadcastTransaction",
                new BroadcastTransaction(transactionProcessor, parameterService, transactionService, propertyService, fluxCapacitor, context.loggers()));
        map.put("calculateFullHash", new CalculateFullHash());
        map.put("cancelAskOrder",
                new CancelAskOrder(parameterService, blockchain, assetExchange, apiTransactionManager, fluxCapacitor));
        map.put("cancelBidOrder",
                new CancelBidOrder(parameterService, blockchain, assetExchange, apiTransactionManager, fluxCapacitor));
        map.put("decryptFrom", new DecryptFrom(parameterService, context.loggers()));
        map.put("dgsListing", new DGSListing(parameterService, blockchain, apiTransactionManager, fluxCapacitor));
        map.put("dgsDelisting", new DGSDelisting(parameterService, blockchain, apiTransactionManager, fluxCapacitor));
        map.put("dgsDelivery", new DGSDelivery(parameterService, blockchain, accountService, apiTransactionManager, fluxCapacitor));
        map.put("dgsFeedback", new DGSFeedback(parameterService, blockchain, accountService, apiTransactionManager, fluxCapacitor));
        map.put("dgsPriceChange", new DGSPriceChange(parameterService, blockchain, apiTransactionManager, fluxCapacitor));
        map.put("dgsPurchase",
                new DGSPurchase(parameterService, blockchain, accountService, timeService, apiTransactionManager, fluxCapacitor));
        map.put("dgsQuantityChange", new DGSQuantityChange(parameterService, blockchain, apiTransactionManager, fluxCapacitor));
        map.put("dgsRefund", new DGSRefund(parameterService, blockchain, accountService, apiTransactionManager, fluxCapacitor));
        map.put("encryptTo", new EncryptTo(parameterService, accountService, fluxCapacitor));
        map.put("generateToken", new GenerateToken(timeService));
        map.put("getAccount", new GetAccount(parameterService, accountService, blockchain, generator));
        map.put("getAccountsWithName", new GetAccountsWithName(accountService));
        map.put("getAccountBlockIds", new GetAccountBlockIds(parameterService, blockchain));
        map.put("getAccountBlocks", new GetAccountBlocks(blockchain, parameterService, blockService, propertyService));
        map.put("getAccountId", new GetAccountId());
        map.put("getAccountPublicKey", new GetAccountPublicKey(parameterService));
        map.put("getAccountTransactionIds", new GetAccountTransactionIds(parameterService, blockchain));
        map.put("getAccountTransactions", new GetAccountTransactions(parameterService, blockchain));
        map.put("getAccountAssets", new GetAccountAssets(parameterService, accountService));
        map.put("sellAlias", new SellAlias(parameterService, blockchain, apiTransactionManager, fluxCapacitor));
        map.put("buyAlias", new BuyAlias(parameterService, blockchain, aliasService, apiTransactionManager, fluxCapacitor));
        map.put("getAlias", new GetAlias(parameterService, aliasService));
        map.put("getAliases", new GetAliases(parameterService, aliasService));
        map.put("getAliasesByName", new GetAliasesByName(aliasService));
        map.put("getAliasesOnSale", new GetAliasesOnSale(aliasService));
        map.put("getTLDs", new GetTLDs(aliasService));
        map.put("getAllAssets", new GetAllAssets(assetExchange, accountService, blockchain));
        map.put("getAsset", new GetAsset(parameterService, assetExchange, accountService, fluxCapacitor, blockchain));
        map.put("getAssetIds", new GetAssetIds(assetExchange));
        map.put("getAssetsByIssuer", new GetAssetsByIssuer(parameterService, assetExchange, accountService, blockchain));
        map.put("getAssetsByOwner", new GetAssetsByOwner(parameterService, assetExchange, accountService, blockchain));
        map.put("getAssetsByName", new GetAssetsByName(assetExchange, accountService, blockchain));
        map.put("getAssetAccounts", new GetAssetAccounts(parameterService, assetExchange, fluxCapacitor));
        map.put("getBalance", new GetBalance(parameterService));
        map.put("getBlock", new GetBlock(blockchain, blockService, propertyService));
        map.put("getBlockId", new GetBlockId(blockchain));
        map.put("getBlocks", new GetBlocks(blockchain, blockService, propertyService));
        map.put("getBlockchainStatus", new GetBlockchainStatus(blockchainProcessor, blockchain, timeService, propertyService));
        map.put("getConstants", new GetConstants(blockchain, propertyService, fluxCapacitor));
        map.put("getDGSGoods", new GetDGSGoods(digitalGoodsStoreService));
        map.put("getDGSGood", new GetDGSGood(parameterService));
        map.put("getDGSPurchases", new GetDGSPurchases(digitalGoodsStoreService));
        map.put("getDGSPurchase", new GetDGSPurchase(parameterService));
        map.put("getDGSPendingPurchases", new GetDGSPendingPurchases(digitalGoodsStoreService));
        map.put("getECBlock", new GetECBlock(blockchain, timeService, economicClustering));
        map.put("getMyInfo", GetMyInfo.instance);
        map.put("getPeer", new GetPeer(context.getPeerManager()));
        map.put("getMyPeerInfo", new GetMyPeerInfo(transactionProcessor));
        map.put("getPeers", new GetPeers(context.getPeerManager()));
        map.put("getState", new GetState(blockchain, assetExchange, accountService, aliasService,
                timeService, atService, generator, propertyService, blockchainProcessor,
                context.getStores().getAccountStore(), context.getPeerManager()));
        map.put("getTime", new GetTime(timeService));
        map.put("getTrades", new GetTrades(parameterService, assetExchange));
        map.put("getTradeJournal", new GetTradeJournal(parameterService, assetExchange));
        map.put("getAllTrades", new GetAllTrades(assetExchange));
        map.put("getAssetTransfers", new GetAssetTransfers(parameterService, accountService, assetExchange));
        map.put("getTransaction", new GetTransaction(transactionProcessor, blockchain));
        map.put("getIndirectIncoming", new GetIndirectIncoming(blockchain, parameterService, indirectIncomingService));
        map.put("getTransactionBytes", new GetTransactionBytes(blockchain, transactionProcessor));
        map.put("getTransactionIds", new GetTransactionIds(parameterService, blockchain));
        map.put("getUnconfirmedTransactionIds",
                new GetUnconfirmedTransactionIds(transactionProcessor, indirectIncomingService, parameterService));
        map.put("getUnconfirmedTransactions",
                new GetUnconfirmedTransactions(transactionProcessor, indirectIncomingService, parameterService));
        map.put("getAccountCurrentAskOrderIds", new GetAccountCurrentAskOrderIds(parameterService, assetExchange));
        map.put("getAccountCurrentBidOrderIds", new GetAccountCurrentBidOrderIds(parameterService, assetExchange));
        map.put("getAccountCurrentAskOrders", new GetAccountCurrentAskOrders(parameterService, assetExchange));
        map.put("getAccountCurrentBidOrders", new GetAccountCurrentBidOrders(parameterService, assetExchange));
        map.put("getAllOpenAskOrders", new GetAllOpenAskOrders(assetExchange));
        map.put("getAllOpenBidOrders", new GetAllOpenBidOrders(assetExchange));
        map.put("getAskOrder", new GetAskOrder(assetExchange));
        map.put("getAskOrderIds", new GetAskOrderIds(parameterService, assetExchange));
        map.put("getAskOrders", new GetAskOrders(parameterService, assetExchange));
        map.put("getBidOrder", new GetBidOrder(assetExchange));
        map.put("getBidOrderIds", new GetBidOrderIds(parameterService, assetExchange));
        map.put("getBidOrders", new GetBidOrders(parameterService, assetExchange));
        map.put("suggestFee", new SuggestFee(feeSuggestionCalculator));
        map.put("issueAsset", new IssueAsset(parameterService, blockchain, apiTransactionManager, fluxCapacitor));
        map.put("mintAsset", new MintAsset(parameterService, blockchain, apiTransactionManager, assetExchange, fluxCapacitor));
        map.put("distributeToAssetHolders", new DistributeToAssetHolders(parameterService, blockchain,
                apiTransactionManager, assetExchange, accountService, fluxCapacitor));
        map.put("addAssetTreasuryAccount", new AddAssetTreasuryAccount(parameterService, assetExchange, blockchain,
                apiTransactionManager, accountService, fluxCapacitor));
        map.put("longConvert", LongConvert.instance);
        map.put("parseTransaction", new ParseTransaction(parameterService, transactionService, context.loggers()));
        map.put("placeAskOrder",
                new PlaceAskOrder(parameterService, blockchain, apiTransactionManager, accountService, fluxCapacitor));
        map.put("placeBidOrder", new PlaceBidOrder(parameterService, blockchain, apiTransactionManager, fluxCapacitor));
        map.put("rsConvert", RSConvert.instance);
        map.put("readMessage", new ReadMessage(blockchain, accountService, context.loggers()));
        map.put("sendMessage", new SendMessage(parameterService, apiTransactionManager, fluxCapacitor));
        map.put("sendMoney", new SendMoney(parameterService, apiTransactionManager, fluxCapacitor));
        map.put("sendMoneyMulti", new SendMoneyMulti(parameterService, blockchain, apiTransactionManager, fluxCapacitor, accountService));
        map.put("sendMoneyMultiSame", new SendMoneyMultiSame(parameterService, blockchain, apiTransactionManager, fluxCapacitor, accountService));
        map.put("setAccountInfo", new SetAccountInfo(parameterService, blockchain, apiTransactionManager, fluxCapacitor));
        map.put("setAlias", new SetAlias(parameterService, blockchain, aliasService, apiTransactionManager, fluxCapacitor));
        map.put("setTLD", new SetTLD(parameterService, blockchain, aliasService, apiTransactionManager, fluxCapacitor));
        map.put("signTransaction", new SignTransaction(parameterService, transactionService, context.loggers()));
        map.put("transferAsset",
                new TransferAsset(parameterService, blockchain, apiTransactionManager, accountService, fluxCapacitor));
        map.put("transferAssetMulti",
                new TransferAssetMulti(parameterService, blockchain, apiTransactionManager, accountService, assetExchange, fluxCapacitor));
        map.put("transferAssetOwnership",
                new TransferAssetOwnership(parameterService, blockchain, apiTransactionManager, assetExchange, fluxCapacitor));
        map.put("getMiningInfo", new GetMiningInfo(blockchain, blockService, generator, propertyService));
        map.put("submitNonce", new SubmitNonce(propertyService, accountService, blockchain, generator));
        map.put("getRewardRecipient", new GetRewardRecipient(parameterService, blockchain, accountService));
        map.put("setRewardRecipient",
                new SetRewardRecipient(parameterService, blockchain, accountService, apiTransactionManager, fluxCapacitor));
        map.put("addCommitment",
                new AddCommitment(parameterService, blockchain, accountService, apiTransactionManager, fluxCapacitor));
        map.put("removeCommitment",
                new RemoveCommitment(parameterService, blockchain, accountService, apiTransactionManager, fluxCapacitor));
        map.put("getAccountsWithRewardRecipient", new GetAccountsWithRewardRecipient(parameterService, accountService));
        map.put("sendMoneyEscrow", new SendMoneyEscrow(parameterService, blockchain, apiTransactionManager, fluxCapacitor, accountService));
        map.put("escrowSign", new EscrowSign(parameterService, blockchain, escrowService, apiTransactionManager, fluxCapacitor));
        map.put("getEscrowTransaction", new GetEscrowTransaction(escrowService));
        map.put("getAccountEscrowTransactions", new GetAccountEscrowTransactions(parameterService, escrowService));
        map.put("sendMoneySubscription",
                new SendMoneySubscription(parameterService, blockchain, apiTransactionManager, fluxCapacitor));
        map.put("subscriptionCancel",
                new SubscriptionCancel(parameterService, subscriptionService, blockchain, apiTransactionManager, fluxCapacitor));
        map.put("getSubscription", new GetSubscription(subscriptionService, aliasService, blockchain));
        map.put("getSubscriptionPayments", new GetSubscriptionPayments(blockchain));
        map.put("getAccountSubscriptions",
                new GetAccountSubscriptions(parameterService, subscriptionService, aliasService, blockchain));
        map.put("getSubscriptionsToAccount", new GetSubscriptionsToAccount(parameterService, subscriptionService, blockchain));
        map.put("createATProgram", new CreateATProgram(parameterService, blockchain, apiTransactionManager, context.getAtConstants(), fluxCapacitor, context.loggers()));
        map.put("getAT", new GetAT(parameterService, blockchain, context.getAtConstants()));
        map.put("getATDetails", new GetATDetails(parameterService));
        map.put("getATs", new GetATs(atService, blockchain, context.getAtConstants()));
        map.put("getATIds", new GetATIds(atService));
        map.put("getATLong", GetATLong.instance);
        map.put("getATMapValue", new GetATMapValue(atStore));
        map.put("getATMapValues", new GetATMapValues(atStore));
        map.put("getAccountATs", new GetAccountATs(parameterService, atService));
        map.put("generateSendTransactionQRCode", new GenerateDeeplinkQRCode(deeplinkQRCodeGenerator, context.loggers()));
        map.put("generateDeeplink", new GenerateDeeplink(context.loggers()));
        map.put("generateDeeplinkQRCode", new GenerateDeeplinkQR(context.loggers()));

        // Calls that require an admin api key:
        map.put("clearUnconfirmedTransactions",
                new ClearUnconfirmedTransactions(transactionProcessor, propertyService));
        map.put("fullReset", new FullReset(blockchainProcessor, propertyService));
        map.put("popOff", new PopOff(blockchainProcessor, blockchain, blockService, propertyService));
        map.put("backupDB", new BackupDB(propertyService, context.getStores().getDbContext()));

        NetworkParameters networkParameters = context.getNetworkParameters();
        if (networkParameters != null) {
            networkParameters.adjustAPIs(map);
        }

        // Bind every handler to this node's logger for the JsonRequestHandler template
        // method's generic request logging (P3-B3, plan §7.2).
        Logger requestLogger = context.loggers().forClass(ApiServlet.class);
        for (HttpRequestHandler handler : map.values()) {
            handler.setRequestLogger(requestLogger);
        }
        return Collections.unmodifiableMap(map);
    }

    public abstract static class JsonRequestHandler extends HttpRequestHandler {

        public JsonRequestHandler(LegacyDocTag[] legacyDocTags, String... parameters) {
            super(legacyDocTags, parameters);
        }

        @Override
        protected void processRequest(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            long startTime = System.currentTimeMillis();

            JsonElement response;
            try {
                response = processRequest(req);
            } catch (ParameterException e) {
                response = e.getErrorResponse();
            } catch (SignumException | RuntimeException e) {
                requestLogger.debug("Error processing API request", e);
                response = ERROR_INCORRECT_REQUEST;
            }

            long processingTime = System.currentTimeMillis() - startTime;
            if (response instanceof JsonObject) {
                JSON.getAsJsonObject(response).addProperty("requestProcessingTime", processingTime);
            }
            if (requestLogger.isDebugEnabled() && processingTime > 20) {
                requestLogger.debug("{} ms - {}", processingTime, req.getParameter("requestType"));
            }

            writeJsonToResponse(resp, response);
        }

        protected abstract JsonElement processRequest(HttpServletRequest request) throws SignumException;

    }

    public abstract static class HttpRequestHandler {

        private final List<String> parameters;
        private final Set<LegacyDocTag> legacyDocTags;

        /**
         * The owning node's logger used for generic API request error/timing logging
         * in the {@link JsonRequestHandler} template method (P3-B3, plan §7.2). Set
         * by the enclosing {@link ApiServlet} right after each handler is created;
         * preserves the original behaviour of logging under the {@code ApiServlet}
         * FQCN. Never {@code null} once the servlet is constructed.
         */
        protected Logger requestLogger;

        protected HttpRequestHandler(LegacyDocTag[] legacyDocTags, String... parameters) {
            this.parameters = Collections.unmodifiableList(Arrays.asList(parameters));
            this.legacyDocTags = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(legacyDocTags)));
        }

        final void setRequestLogger(Logger requestLogger) {
            this.requestLogger = requestLogger;
        }

        final List<String> getParameters() {
            return parameters;
        }

        final Set<LegacyDocTag> getAPITags() {
            return legacyDocTags;
        }

        protected abstract void processRequest(HttpServletRequest req, HttpServletResponse resp) throws IOException;

        protected void addErrorMessage(HttpServletResponse resp, JsonElement msg) throws IOException {
            writeJsonToResponse(resp, msg);
        }

        final void validateParams(HttpServletRequest req) throws ParameterException {
            for (String parameter : req.getParameterMap().keySet()) {
                // _ is a parameter used in eg. jquery to avoid caching queries
                if (!this.parameters.contains(parameter) && !parameter.equals("_") && !parameter.equals("requestType"))
                    throw new ParameterException(JSONResponses.incorrectUnknown(parameter));
            }
        }

        boolean requirePost() {
            return false;
        }
    }

    private static void writeJsonToResponse(HttpServletResponse resp, JsonElement msg) throws IOException {
        resp.setContentType("application/json; charset=UTF-8");
        try (Writer writer = resp.getWriter()) {
            JSON.writeTo(msg, writer);
        }
    }

    private final boolean enforcePost;
    private final String allowedOrigins;

    public final Map<String, HttpRequestHandler> apiRequestHandlers;

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) {
        try {
            process(req, resp);
        } catch (Exception e) { // We don't want to send exception information to client...
            resp.setStatus(HttpStatus.INTERNAL_SERVER_ERROR_500);
            logger.warn("Error handling request", e);
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) {
        doGet(req, resp);
    }

    @Override
    protected void doOptions(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        doGet(req, resp);
    }

    private void process(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS, HEAD");
        resp.setHeader("Access-Control-Allow-Origin", allowedOrigins);
        resp.setHeader("Access-Control-Allow-Headers", allowedOrigins);
        resp.setHeader("Cache-Control", "no-cache, no-store, must-revalidate, private");
        resp.setHeader("Pragma", "no-cache");
        resp.setDateHeader("Expires", 0);

        if (allowedBotHosts != null) {
            InetAddress remoteAddress = InetAddress.getByName(req.getRemoteHost());
            boolean allowed = false;
            for (Subnet allowedSubnet : allowedBotHosts) {
                if (allowedSubnet.isInNet(remoteAddress)) {
                    allowed = true;
                    break;
                }
            }
            if (!allowed) {
                resp.setStatus(HttpStatus.FORBIDDEN_403);
                writeJsonToResponse(resp, ERROR_NOT_ALLOWED);
                return;
            }
        }

        if ("OPTIONS".equals(req.getMethod())) {
            // For HTTP OPTIONS reply with ACCEPTED status code -- per CORS handshake
            resp.setStatus(HttpServletResponse.SC_ACCEPTED);
            return;
        }

        String requestType = req.getParameter("requestType");
        if (requestType == null) {
            resp.setStatus(HttpStatus.NOT_FOUND_404);
            writeJsonToResponse(resp, ERROR_MISSING_REQUEST);
            return;
        }

        HttpRequestHandler apiRequestHandler = apiRequestHandlers.get(requestType);
        if (apiRequestHandler == null) {
            resp.setStatus(HttpStatus.NOT_FOUND_404);
            writeJsonToResponse(resp, ERROR_MISSING_REQUEST);
            return;
        }

        if (enforcePost && apiRequestHandler.requirePost() && !"POST".equals(req.getMethod())) {
            resp.setStatus(HttpStatus.METHOD_NOT_ALLOWED_405);
            writeJsonToResponse(resp, ERROR_NOT_ALLOWED);
            return;
        }

        try {
            if (!acceptSurplusParams)
                apiRequestHandler.validateParams(req);
            apiRequestHandler.processRequest(req, resp);
        } catch (ParameterException e) {
            writeJsonToResponse(resp, e.getErrorResponse());
        } catch (RuntimeException e) {
            logger.debug("Error processing API request", e);
            resp.setStatus(HttpStatus.INTERNAL_SERVER_ERROR_500);
            writeJsonToResponse(resp, ERROR_INCORRECT_REQUEST);
        }
    }
}
