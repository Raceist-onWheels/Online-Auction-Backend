package com.auction.service;

import com.auction.dto.DTOs.CreateAuctionRequest;
import com.auction.model.Auction;
import com.auction.model.User;
import com.auction.repository.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuctionServiceTest {
    @Mock AuctionRepository auctions;
    @Mock UserRepository users;
    @Mock BidRepository bids;
    @InjectMocks AuctionService service;

    private final CreateAuctionRequest request = new CreateAuctionRequest();

    @BeforeEach
    void sellerAndListing() {
        User seller = new User();
        seller.setId(1L);
        seller.setRole(User.Role.SELLER);
        when(users.findByEmail("seller@example.com")).thenReturn(Optional.of(seller));
        request.setTitle("Cricket bat");
        request.setBasePrice(new BigDecimal("1500"));
        request.setEndTime(LocalDateTime.now().plusDays(2));
    }

    @ParameterizedTest
    @CsvSource({"-1, ACTIVE", "1, PENDING"})
    void initializesPriceAndStatus(int startOffsetDays, String expectedStatus) {
        request.setStartTime(LocalDateTime.now().plusDays(startOffsetDays));
        when(auctions.save(any(Auction.class))).thenAnswer(call -> call.getArgument(0));

        var result = service.createAuction(request, "seller@example.com");

        assertThat(result.getCurrentPrice()).isEqualByComparingTo("1500");
        assertThat(result.getStatus()).isEqualTo(expectedStatus);
        assertThat(result.getSeller().getId()).isEqualTo(1L);
    }

    @Test
    void endBeforeStartCannotBeSaved() {
        request.setStartTime(request.getEndTime().plusMinutes(1));
        assertThatThrownBy(() -> service.createAuction(request, "seller@example.com"))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("End time must be after start time");
        verifyNoInteractions(auctions);
    }
}
