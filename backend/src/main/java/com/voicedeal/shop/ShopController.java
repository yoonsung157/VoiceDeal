package com.voicedeal.shop;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.CurrentUserProvider;
import jakarta.servlet.http.HttpServletRequest;

/** 상점(/api/shop). 로그인한 회원만 쓴다. */
@RestController
@Profile("!skeleton")
@RequestMapping("/api/shop")
public class ShopController {
    private final ShopService shop;
    private final CurrentUserProvider currentUser;
    public ShopController(ShopService shop, CurrentUserProvider currentUser) { this.shop = shop; this.currentUser = currentUser; }
    public record BuyRequest(UUID requestId) {}
    public record EquipRequest(String itemId) {}

    @GetMapping
    public ShopService.Shop view(HttpServletRequest http) { return shop.view(currentUser.requireUserId(http)); }

    @PostMapping("/{itemId}/buy")
    public ShopService.BuyResult buy(HttpServletRequest http, @PathVariable String itemId, @RequestBody BuyRequest body) {
        return shop.buy(currentUser.requireUserId(http), itemId, body.requestId());
    }

    @PostMapping("/equip")
    public ShopService.Shop equip(HttpServletRequest http, @RequestBody EquipRequest body) {
        if (body.itemId() == null || body.itemId().isBlank()) throw ApiException.badRequest("INVALID_ITEM", "착용할 상품을 골라 주세요.");
        return shop.equip(currentUser.requireUserId(http), body.itemId());
    }
}
