package com.securedev.backend.home;

import com.securedev.backend.home.HomeResponses.HomeResponse;

/**
 * Home dashboard: everything Home shows for the signed-in member, filtered on the server by company, project access
 * and permissions (the page only hides what it was never sent).
 */
public interface HomeService {

    HomeResponse getHome();

    /** One project the member is in (or any company project for projects.manage); 404 otherwise. */
    HomeResponses.ProjectOverviewResponse getProjectOverview(Long projectId);
}
