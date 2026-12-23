package com.securedev.backend.member;

import com.securedev.backend.member.MemberResponses.ChangeRoleRequest;
import com.securedev.backend.member.MemberResponses.MemberResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Feature O3: the company's members. */
@RestController
@RequestMapping("/api/v1/members")
public class MemberController {

    private final MemberService memberService;

    public MemberController(MemberService memberService) {
        this.memberService = memberService;
    }

    @GetMapping
    public List<MemberResponse> listMembers() {
        return memberService.listMembers();
    }

    @PutMapping("/{userAccountId}/role")
    public MemberResponse changeRole(@PathVariable Long userAccountId, @RequestBody ChangeRoleRequest request) {
        return memberService.changeRole(userAccountId, request);
    }

    @DeleteMapping("/{userAccountId}")
    public ResponseEntity<Void> removeMember(@PathVariable Long userAccountId) {
        memberService.removeMember(userAccountId);
        return ResponseEntity.noContent().build();
    }
}
