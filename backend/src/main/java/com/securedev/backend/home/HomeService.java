package com.securedev.backend.home;

import com.securedev.backend.home.HomeResponses.HomeResponse;

/**
 * Home dashboard: everything Home shows for the signed-in member, filtered on the server by company, project access
 * and permissions (the page only hides what it was never sent).
 */
public interface HomeService {

    HomeResponse getHome();

    /**
     * Feature M: recent activity, one keyset page (newest first, at most 50).
     *
     * @param scope MINE, or TEAM (the projects where the member holds audit.view)
     */
    HomeResponses.ActivityPageResponse activityPage(String scope, String cursor, Integer size);

    /** One project the member is in (or any company project for projects.manage); 404 otherwise. */
    HomeResponses.ProjectOverviewResponse getProjectOverview(Long projectId);
}
