package com.securedev.backend.home;

import com.securedev.backend.home.HomeResponses.HomeResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Home dashboard: one call for the whole page. */
@RestController
public class HomeController {

    private final HomeService homeService;

    public HomeController(HomeService homeService) {
        this.homeService = homeService;
    }

    @GetMapping("/api/v1/home")
    public ResponseEntity<HomeResponse> getHome() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(homeService.getHome());
    }

    @GetMapping("/api/v1/projects/{projectId}/overview")
    public ResponseEntity<HomeResponses.ProjectOverviewResponse> getProjectOverview(@PathVariable Long projectId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(homeService.getProjectOverview(projectId));
    }
}
