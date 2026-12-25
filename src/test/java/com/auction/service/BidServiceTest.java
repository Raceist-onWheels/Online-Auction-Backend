package com.auction.service;

import com.auction.dto.DTOs.BidUpdateMessage;
import com.auction.model.*;
import com.auction.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BidServiceTest {
    @Mock BidRepository bids;
    @Mock AuctionRepository auctions;
    @Mock AutoBidConfigRepository configs;
    @Mock UserRepository users;
    @Mock SimpMessagingTemplate messages;
    @InjectMocks BidService service;

    private final Auction auction = new Auction();
    private final User buyer = new User();

    @BeforeEach
    void activeAuction() {
        User seller = new User();
        seller.setId(1L);
        seller.setRole(User.Role.SELLER);
        buyer.setId(2L);
        buyer.setRole(User.Role.BUYER);
        auction.setId(7L);
        auction.setSeller(seller);
        auction.setStatus(Auction.AuctionStatus.ACTIVE);
        auction.setCurrentPrice(new BigDecimal("100"));
        when(auctions.findById(7L)).thenReturn(Optional.of(auction));
    }

    @ParameterizedTest
    @ValueSource(strings = {"99.99", "100.00"})
    void rejectsBidsThatDoNotRaiseThePrice(String amount) {
        var error = assertThrows(RuntimeException.class, () ->
                service.placeBid(7L, new BigDecimal(amount), "buyer@example.com", false, null));

        assertThat(error).hasMessageContaining("Bid must be higher");
        assertThat(auction.getCurrentPrice()).isEqualByComparingTo("100");
        verify(auctions, never()).save(any());
        verifyNoInteractions(users, bids, configs, messages);
    }

    @ParameterizedTest
    @EnumSource(value = Auction.AuctionStatus.class, names = "ACTIVE", mode = EnumSource.Mode.EXCLUDE)
    void rejectsInactiveAuction(Auction.AuctionStatus status) {
        auction.setStatus(status);
        assertThat(assertThrows(RuntimeException.class, () ->
                service.placeBid(7L, new BigDecimal("110"), "buyer@example.com", false, null)))
                .hasMessage("Auction is not active");
        verifyNoInteractions(bids, configs, messages);
    }

    @Test
    void sellerCannotBidOnOwnAuction() {
        when(users.findByEmail("seller@example.com")).thenReturn(Optional.of(auction.getSeller()));
        assertThat(assertThrows(RuntimeException.class, () ->
                service.placeBid(7L, new BigDecimal("110"), "seller@example.com", false, null)))
                .hasMessageContaining("Sellers cannot bid");
        verifyNoInteractions(bids, messages);
    }

    @Test
    void onePaisaIncreaseIsSavedAndAnnounced() {
        when(users.findByEmail("buyer@example.com")).thenReturn(Optional.of(buyer));
        when(bids.countByAuctionId(7L)).thenReturn(1L);
        var amount = new BigDecimal("100.01");

        var result = service.placeBid(7L, amount, "buyer@example.com", false, null);

        assertThat(result.getAmount()).isEqualByComparingTo(amount);
        assertThat(auction.getCurrentPrice()).isEqualByComparingTo(amount);
        verify(auctions).save(auction);
        var saved = ArgumentCaptor.forClass(Bid.class);
        verify(bids).save(saved.capture());
        assertThat(saved.getValue().getBidder()).isSameAs(buyer);
        assertThat(saved.getValue().getAmount()).isEqualByComparingTo(amount);
        var event = ArgumentCaptor.forClass(BidUpdateMessage.class);
        verify(messages).convertAndSend(eq("/topic/auction/7"), event.capture());
        assertThat(event.getValue().getEventType()).isEqualTo("BID_PLACED");
        assertThat(event.getValue().getNewPrice()).isEqualByComparingTo(amount);
        assertThat(event.getValue().getTotalBids()).isOne();
    }

    @Test
    void autoBidStopsAtBudgetWhenIncrementWouldOvershoot() {
        User rival = new User();
        rival.setId(3L);
        rival.setRole(User.Role.BUYER);
        AutoBidConfig config = new AutoBidConfig();
        config.setUser(rival);
        config.setIncrement(new BigDecimal("10"));
        config.setMaxAmount(new BigDecimal("115"));
        when(configs.findActiveConfigsByAuctionId(7L)).thenReturn(List.of(config));
        when(users.findByEmail("buyer@example.com")).thenReturn(Optional.of(buyer));

        var manual = service.placeBid(7L, new BigDecimal("110"), "buyer@example.com", false, null);

        assertThat(manual.getAmount()).isEqualByComparingTo("110");
        assertThat(auction.getCurrentPrice()).isEqualByComparingTo("115");
        var history = ArgumentCaptor.forClass(Bid.class);
        verify(bids, times(2)).save(history.capture());
        Bid response = history.getAllValues().get(1);
        assertThat(response.isAutoBid()).isTrue();
        assertThat(response.getBidder()).isSameAs(rival);
        assertThat(response.getAmount()).isEqualByComparingTo("115");
    }
}
