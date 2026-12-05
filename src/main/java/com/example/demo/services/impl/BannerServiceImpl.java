package com.example.demo.services.impl;

import com.example.demo.dto.banner.BannerCreateDto;
import com.example.demo.dto.banner.BannerDeleteDto;
import com.example.demo.dto.banner.BannerListDto;
import com.example.demo.dto.banner.BannerUpdateDto;
import com.example.demo.dto.enums.BannerType;
import com.example.demo.model.Banner;
import com.example.demo.repository.BannerRepository;
import com.example.demo.services.storage.FileStorageService;
import com.example.demo.services.BannerService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Service
@RequiredArgsConstructor
public class BannerServiceImpl implements BannerService {

    private final BannerRepository bannerRepository;

    private final FileStorageService fileStorageService;

    @Override
    public Banner getBanner(BannerType bannerType) {
        Banner banner = bannerRepository
                .findFirstByBannerTypeAndIsActiveTrueOrderByIdDesc(bannerType)
                .orElse(null);

        if (banner == null) {
            banner = bannerRepository
                    .findFirstByBannerTypeAndIsActiveTrueOrderByIdDesc(BannerType.DEFAULT)
                    .orElse(null);
        }
        // Pages use banner.photoUrl etc. without null checks; never return null so they render even
        // when no banner has been configured yet (e.g. a fresh database).
        return banner != null ? banner : fallbackBanner();
    }

    /** Not persisted: only used for rendering when the database has no active banner. */
    private static Banner fallbackBanner() {
        Banner b = new Banner();
        b.setBannerType(BannerType.DEFAULT);
        b.setPhotoUrl("/images/bg_1.jpg");
        b.setActive(true);
        return b;
    }

    @Override
    public List<BannerListDto> getAll() {
        return bannerRepository.findAllByOrderByIdDesc()
                .stream()
                .map(b -> new BannerListDto(
                        b.getId(),
                        b.getTitle(),
                        b.getPhotoUrl(),
                        b.isActive(),
                        b.getBannerType()
                ))
                .toList();
    }

    @Override
    public BannerUpdateDto getByIdForUpdate(Long id) {
        Banner b = bannerRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Banner tapılmadı: " + id));

        BannerUpdateDto dto = new BannerUpdateDto();
        dto.setId(b.getId());
        dto.setTitle(b.getTitle());
        dto.setDescription(b.getDescription());
        dto.setPhotoUrl(b.getPhotoUrl());
        dto.setVideoUrl(b.getVideoUrl());
        dto.setButtonText(b.getButtonText());
        dto.setButtonUrl(b.getButtonUrl());
        dto.setBannerType(b.getBannerType());
        dto.setActive(b.isActive());
        return dto;
    }

    @Override
    public void create(BannerCreateDto dto, MultipartFile photo) {
        Banner b = new Banner();
        b.setTitle(dto.getTitle());
        b.setDescription(dto.getDescription());
        b.setVideoUrl(dto.getVideoUrl());
        b.setButtonText(dto.getButtonText());
        b.setButtonUrl(dto.getButtonUrl());
        b.setBannerType(dto.getBannerType());
        b.setActive(dto.isActive());

        String savedPhotoUrl = fileStorageService.storeBannerImage(photo);
        if (savedPhotoUrl != null) b.setPhotoUrl(savedPhotoUrl);
        else b.setPhotoUrl(dto.getPhotoUrl());

        bannerRepository.save(b);
    }

    @Override
    public void update(BannerUpdateDto dto, MultipartFile photo) {
        Banner b = bannerRepository.findById(dto.getId())
                .orElseThrow(() -> new IllegalArgumentException("Banner tapılmadı: " + dto.getId()));

        b.setTitle(dto.getTitle());
        b.setDescription(dto.getDescription());
        b.setVideoUrl(dto.getVideoUrl());
        b.setButtonText(dto.getButtonText());
        b.setButtonUrl(dto.getButtonUrl());
        b.setBannerType(dto.getBannerType());
        b.setActive(dto.isActive());

        String savedPhotoUrl = fileStorageService.storeBannerImage(photo);
        if (savedPhotoUrl != null) b.setPhotoUrl(savedPhotoUrl);
        else if (org.springframework.util.StringUtils.hasText(dto.getPhotoUrl())) b.setPhotoUrl(dto.getPhotoUrl());

        bannerRepository.save(b);
    }

    @Override
    public void delete(BannerDeleteDto dto) {
        Banner b = bannerRepository.findById(dto.getId())
                .orElseThrow(() -> new IllegalArgumentException("Banner tapılmadı: " + dto.getId()));

        if (dto.isHardDelete()) {
            bannerRepository.delete(b);
        } else {
            b.setActive(false);
            bannerRepository.save(b);
        }
    }

    private void deactivateOthers(BannerType type, Long excludeId) {
        List<Banner> actives = bannerRepository.findAllByBannerTypeAndIsActiveTrue(type);

        for (Banner x : actives) {
            if (excludeId != null && excludeId.equals(x.getId())) continue;
            x.setActive(false);
        }

        bannerRepository.saveAll(actives);
    }

}
