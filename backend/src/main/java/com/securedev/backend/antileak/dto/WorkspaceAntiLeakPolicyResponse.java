package com.securedev.backend.antileak.dto;

/**
 * What the browser must enforce in one workspace.
 *
 * @param copyLineLimit    max lines the user may copy at once (0 = copying blocked)
 * @param watermarkEnabled whether the editor shows the watermark
 * @param watermarkText    "&lt;caller's GitHub login&gt; · &lt;server time, UTC&gt;" (null when the watermark is off);
 *                         never an email address
 */
public record WorkspaceAntiLeakPolicyResponse(
        int copyLineLimit,
        boolean watermarkEnabled,
        String watermarkText
) {
}
