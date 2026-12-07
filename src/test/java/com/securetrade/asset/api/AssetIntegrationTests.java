package com.securetrade.asset.api;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.repository.AssetRepository;
import com.securetrade.asset.service.AssetService;
import com.securetrade.common.exception.AssetInactiveException;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.domain.UserRole;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.security.JwtService;
import com.securetrade.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AssetIntegrationTests extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private AssetRepository assetRepository;

    @Autowired
    private AssetService assetService;

    private String userToken;
    private String adminToken;

    @BeforeEach
    void setUp() {
        User regularUser = new User("asset.user@example.com", passwordEncoder.encode("SecureTrade@123"), "Regular User");
        userRepository.saveAndFlush(regularUser);
        userToken = jwtService.generateToken(regularUser);

        User adminUser = new User("asset.admin@example.com", passwordEncoder.encode("SecureTrade@123"), "Admin User");
        adminUser.changeRole(UserRole.ADMIN);
        userRepository.saveAndFlush(adminUser);
        adminToken = jwtService.generateToken(adminUser);
    }

    @Test
    @DisplayName("1. Unauthenticated requests to catalog and admin asset endpoints are rejected with 401")
    void unauthenticatedRequestsAreRejected() throws Exception {
        mockMvc.perform(get("/api/v1/assets"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        mockMvc.perform(get("/api/v1/assets/AAPL"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/admin/assets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(patch("/api/v1/admin/assets/" + UUID.randomUUID() + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\": false}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("2. Authenticated USER can list seeded catalog and retrieve asset details with distinct precisions")
    void userCanListAndRetrieveSeededAssets() throws Exception {
        mockMvc.perform(get("/api/v1/assets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(6))
                .andExpect(jsonPath("$.items[0].symbol").value("AAPL"))
                .andExpect(jsonPath("$.items[0].active").value(true));

        mockMvc.perform(get("/api/v1/assets/btc")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.symbol").value("BTC"))
                .andExpect(jsonPath("$.assetType").value("CRYPTO"))
                .andExpect(jsonPath("$.quantityPrecision").value(8))
                .andExpect(jsonPath("$.pricePrecision").value(2))
                .andExpect(jsonPath("$.quoteCurrencyPrecision").value(4))
                .andExpect(jsonPath("$.active").value(true));

        mockMvc.perform(get("/api/v1/assets/xau")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.symbol").value("XAU"))
                .andExpect(jsonPath("$.quantityPrecision").value(4))
                .andExpect(jsonPath("$.pricePrecision").value(4));
    }

    @Test
    @DisplayName("3. Authenticated USER cannot create, update, or deactivate assets (403 Forbidden)")
    void userCannotPerformAdminAssetOperations() throws Exception {
        Asset existing = assetRepository.findBySymbolIgnoreCase("AAPL").orElseThrow();

        String createBody = """
                {
                    "symbol": "TSLA",
                    "name": "Tesla Inc. (Simulated)",
                    "assetType": "EQUITY",
                    "quoteCurrency": "USD",
                    "quantityPrecision": 4,
                    "pricePrecision": 2,
                    "quoteCurrencyPrecision": 4,
                    "referencePrice": 240.00
                }
                """;

        mockMvc.perform(post("/api/v1/admin/assets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value("Access denied"));

        String updateBody = """
                {
                    "name": "Hacked Apple",
                    "assetType": "EQUITY",
                    "quoteCurrency": "USD",
                    "quantityPrecision": 4,
                    "pricePrecision": 2,
                    "quoteCurrencyPrecision": 4,
                    "referencePrice": 1.00
                }
                """;

        mockMvc.perform(put("/api/v1/admin/assets/" + existing.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/v1/admin/assets/" + existing.getId() + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\": false}"))
                .andExpect(status().isForbidden());

        assertTrue(assetRepository.findBySymbolIgnoreCase("TSLA").isEmpty());
        assertTrue(assetRepository.findById(existing.getId()).orElseThrow().isActive());
    }

    @Test
    @DisplayName("4. ADMIN can create, update, deactivate, and reactivate assets; inactive assets are identified and blocked from trading")
    void adminLifecycleAndInactiveAssetHandling() throws Exception {
        String createBody = """
                {
                    "symbol": "sol",
                    "name": "Solana (Simulated)",
                    "assetType": "CRYPTO",
                    "quoteCurrency": "usd",
                    "quantityPrecision": 6,
                    "pricePrecision": 3,
                    "quoteCurrencyPrecision": 4,
                    "referencePrice": 145.125
                }
                """;

        MvcResult createResult = mockMvc.perform(post("/api/v1/admin/assets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.symbol").value("SOL"))
                .andExpect(jsonPath("$.quoteCurrency").value("USD"))
                .andExpect(jsonPath("$.quantityPrecision").value(6))
                .andExpect(jsonPath("$.pricePrecision").value(3))
                .andExpect(jsonPath("$.active").value(true))
                .andReturn();

        JsonNode createdJson = objectMapper.readTree(createResult.getResponse().getContentAsString());
        UUID solId = UUID.fromString(createdJson.get("id").asString());

        // Update asset
        String updateBody = """
                {
                    "name": "Solana Updated (Simulated)",
                    "assetType": "CRYPTO",
                    "quoteCurrency": "USD",
                    "quantityPrecision": 8,
                    "pricePrecision": 4,
                    "quoteCurrencyPrecision": 4,
                    "referencePrice": 150.2500
                }
                """;

        mockMvc.perform(put("/api/v1/admin/assets/" + solId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Solana Updated (Simulated)"))
                .andExpect(jsonPath("$.quantityPrecision").value(8))
                .andExpect(jsonPath("$.pricePrecision").value(4));

        // Deactivate asset
        mockMvc.perform(patch("/api/v1/admin/assets/" + solId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\": false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        // Inactive asset is visible with active=false and filterable via ?active=false
        mockMvc.perform(get("/api/v1/assets/SOL")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(get("/api/v1/assets?active=false")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].symbol").value("SOL"))
                .andExpect(jsonPath("$.items[0].active").value(false));

        // Inactive asset cannot be used for future trading
        assertThrows(AssetInactiveException.class, () -> assetService.getTradableAssetById(solId));
        assertThrows(AssetInactiveException.class, () -> assetService.getTradableAssetBySymbol("SOL"));

        // Reactivate
        mockMvc.perform(patch("/api/v1/admin/assets/" + solId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\": true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));

        assertDoesNotThrow(() -> assetService.getTradableAssetById(solId));
    }

    @Test
    @DisplayName("5. Duplicate symbols and invalid precisions are rejected")
    void duplicateSymbolsAndInvalidPrecisionsAreRejected() throws Exception {
        // Case-insensitive duplicate against seeded BTC
        String duplicateBody = """
                {
                    "symbol": "btc",
                    "name": "Duplicate BTC",
                    "assetType": "CRYPTO",
                    "quoteCurrency": "USD",
                    "quantityPrecision": 8,
                    "pricePrecision": 2,
                    "quoteCurrencyPrecision": 4
                }
                """;

        MvcResult dupResult = mockMvc.perform(post("/api/v1/admin/assets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(duplicateBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("An asset with this symbol already exists"))
                .andReturn();

        String body = dupResult.getResponse().getContentAsString();
        assertFalse(body.contains("uq_assets_symbol_upper"));
        assertFalse(body.contains("SQL"));

        // Invalid quantity precision (> 8) -> 400 with fieldErrors
        String invalidQtyPrecision = """
                {
                    "symbol": "BADQ",
                    "name": "Bad Precision",
                    "assetType": "CRYPTO",
                    "quoteCurrency": "USD",
                    "quantityPrecision": 9,
                    "pricePrecision": 2,
                    "quoteCurrencyPrecision": 4
                }
                """;

        mockMvc.perform(post("/api/v1/admin/assets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidQtyPrecision))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.quantityPrecision").exists());

        // Invalid currency precision (> 4) -> 400 with fieldErrors
        String invalidCurrencyPrecision = """
                {
                    "symbol": "BADC",
                    "name": "Bad Currency Precision",
                    "assetType": "CRYPTO",
                    "quoteCurrency": "USD",
                    "quantityPrecision": 4,
                    "pricePrecision": 2,
                    "quoteCurrencyPrecision": 5
                }
                """;

        mockMvc.perform(post("/api/v1/admin/assets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidCurrencyPrecision))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.quoteCurrencyPrecision").exists());

        // Reference price scale exceeding pricePrecision -> 400
        String badRefPricePrecision = """
                {
                    "symbol": "BADP",
                    "name": "Bad Ref Price",
                    "assetType": "EQUITY",
                    "quoteCurrency": "USD",
                    "quantityPrecision": 4,
                    "pricePrecision": 2,
                    "quoteCurrencyPrecision": 4,
                    "referencePrice": 10.123
                }
                """;

        mockMvc.perform(post("/api/v1/admin/assets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badRefPricePrecision))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("6. Mass assignment cannot overwrite server-controlled fields (id, symbol, active via PUT)")
    void massAssignmentIsPrevented() throws Exception {
        UUID forgedId = UUID.fromString("99999999-9999-9999-9999-999999999999");

        String forgedCreate = """
                {
                    "id": "%s",
                    "symbol": "NVDA",
                    "name": "NVIDIA Corp (Simulated)",
                    "assetType": "EQUITY",
                    "quoteCurrency": "USD",
                    "quantityPrecision": 4,
                    "pricePrecision": 2,
                    "quoteCurrencyPrecision": 4,
                    "referencePrice": 120.00
                }
                """.formatted(forgedId);

        MvcResult createResult = mockMvc.perform(post("/api/v1/admin/assets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(forgedCreate))
                .andExpect(status().isCreated())
                .andReturn();

        UUID actualId = UUID.fromString(
                objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asString()
        );
        assertNotEquals(forgedId, actualId);

        // Attempt to change symbol or active via PUT update
        String forgedUpdate = """
                {
                    "id": "%s",
                    "symbol": "HACKED",
                    "active": false,
                    "name": "NVIDIA Updated",
                    "assetType": "EQUITY",
                    "quoteCurrency": "USD",
                    "quantityPrecision": 4,
                    "pricePrecision": 2,
                    "quoteCurrencyPrecision": 4,
                    "referencePrice": 125.00
                }
                """.formatted(forgedId);

        mockMvc.perform(put("/api/v1/admin/assets/" + actualId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(forgedUpdate))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(actualId.toString()))
                .andExpect(jsonPath("$.symbol").value("NVDA"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.name").value("NVIDIA Updated"));
    }
}
