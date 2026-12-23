package com.securedev.backend.access;

import com.securedev.backend.access.RoleResponses.CustomRoleRequest;
import com.securedev.backend.access.RoleResponses.RoleResponse;
import com.securedev.backend.access.RoleResponses.RolesResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Feature O3: built-in and custom roles. */
@RestController
@RequestMapping("/api/v1/roles")
public class RoleController {

    private final RoleService roleService;

    public RoleController(RoleService roleService) {
        this.roleService = roleService;
    }

    @GetMapping
    public RolesResponse listRoles() {
        return roleService.listRoles();
    }

    @PostMapping
    public ResponseEntity<RoleResponse> createRole(@RequestBody CustomRoleRequest request) {
        return ResponseEntity.status(201).body(roleService.createRole(request));
    }

    @PutMapping("/{customRoleId}")
    public RoleResponse updateRole(@PathVariable Long customRoleId, @RequestBody CustomRoleRequest request) {
        return roleService.updateRole(customRoleId, request);
    }

    @DeleteMapping("/{customRoleId}")
    public ResponseEntity<Void> deleteRole(@PathVariable Long customRoleId) {
        roleService.deleteRole(customRoleId);
        return ResponseEntity.noContent().build();
    }
}
