package com.example.demo.services.impl;

import com.example.demo.dto.about.AboutUpdateDto;
import com.example.demo.model.About;
import com.example.demo.repository.AboutRepository;
import com.example.demo.services.storage.FileStorageService;
import com.example.demo.services.AboutService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;


@Service
@RequiredArgsConstructor
public class AboutServiceImpl implements AboutService {

    private final AboutRepository aboutRepository;

    private final FileStorageService fileStorageService;

    @Override
    public About getAbout() {
        About about = aboutRepository.findTopByOrderByIdAsc();

        if (about == null) {
            about = new About();
            about.setPageTitle("About");
            about.setSectionTitle("About");
            about.setDescription("");
            about.setImageUrl(null);

            about.setActive(true);

            aboutRepository.save(about);
        }

        return about;
    }

    @Override
    public About getActiveAbout() {
        About active = aboutRepository.findByIsActiveTrue();
        if (active != null) return active;

        return aboutRepository.findTopByOrderByIdAsc();
    }

    @Override
    public void update(AboutUpdateDto dto, MultipartFile image) {
        About about = getAbout();

        about.setPageTitle(dto.getPageTitle());
        about.setSectionTitle(dto.getSectionTitle());
        about.setDescription(dto.getDescription());

        String savedImage = fileStorageService.storeAboutImage(image);
        if (savedImage != null) {
            about.setImageUrl(savedImage);
        } else {
            if (StringUtils.hasText(dto.getImageUrl())) {
                about.setImageUrl(dto.getImageUrl());
            }
        }

        about.setActive(true);

        aboutRepository.save(about);
    }

}
