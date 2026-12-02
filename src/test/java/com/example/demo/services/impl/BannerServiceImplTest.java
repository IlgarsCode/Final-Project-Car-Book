package com.example.demo.services.impl;

import com.example.demo.dto.enums.BannerType;
import com.example.demo.model.Banner;
import com.example.demo.repository.BannerRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BannerServiceImplTest {

    @Mock BannerRepository bannerRepository;
    @InjectMocks BannerServiceImpl service;

    @Test
    void pageSpecificBannerWins() {
        Banner home = new Banner();
        home.setTitle("Home");
        when(bannerRepository.findFirstByBannerTypeAndIsActiveTrueOrderByIdDesc(BannerType.HOME))
                .thenReturn(Optional.of(home));

        assertThat(service.getBanner(BannerType.HOME)).isSameAs(home);
    }

    @Test
    void defaultBannerIsUsedWhenThePageHasNone() {
        Banner def = new Banner();
        when(bannerRepository.findFirstByBannerTypeAndIsActiveTrueOrderByIdDesc(BannerType.CAR)).thenReturn(Optional.empty());
        when(bannerRepository.findFirstByBannerTypeAndIsActiveTrueOrderByIdDesc(BannerType.DEFAULT))
                .thenReturn(Optional.of(def));

        assertThat(service.getBanner(BannerType.CAR)).isSameAs(def);
    }

    @Test
    void neverReturnsNullWhenNoBannerIsConfigured() {
        when(bannerRepository.findFirstByBannerTypeAndIsActiveTrueOrderByIdDesc(any())).thenReturn(Optional.empty());

        Banner banner = service.getBanner(BannerType.HOME);

        assertThat(banner).isNotNull();
        assertThat(banner.getPhotoUrl()).isEqualTo("/images/bg_1.jpg");
        assertThat(banner.getId()).isNull();                 // not persisted
        verify(bannerRepository, never()).save(any());
    }
}
