package com.koda.dev.core.data.skills

import com.koda.dev.core.model.CuratedSkillEntry

object CuratedSkillsCatalog {

    val entries: List<CuratedSkillEntry> = listOf(
        CuratedSkillEntry(
            slug = "animate",
            title = "UI Animations (Emil Kowalski)",
            description = "Purposeful web & app motion curves, springs, and interruption patterns.",
            source = "emilkowalski/skills",
            skillPathHint = "animate",
            category = "UI & Design"
        ),
        CuratedSkillEntry(
            slug = "emil-design-eng",
            title = "Design Engineering Polish",
            description = "UI polish, micro-interactions, typography, and component craft.",
            source = "emilkowalski/skills",
            skillPathHint = "emil-design-eng",
            category = "UI & Design"
        ),
        CuratedSkillEntry(
            slug = "break-ui",
            title = "Break UI Edge-Case Audit",
            description = "Stress-test UIs with worst-case names, counts, RTL, and overflow inputs.",
            source = "emilkowalski/skills",
            skillPathHint = "break-ui",
            category = "Testing"
        ),
        CuratedSkillEntry(
            slug = "skill-creator",
            title = "Skill Creator (Anthropic)",
            description = "Create, structure, and evaluate new reusable SKILL.md packages.",
            source = "anthropics/skills",
            skillPathHint = "skill-creator",
            category = "Workflow"
        ),
        CuratedSkillEntry(
            slug = "webapp-testing",
            title = "Web App Testing (Anthropic)",
            description = "Automated browser verification, console checks, and UI smoke testing.",
            source = "anthropics/skills",
            skillPathHint = "webapp-testing",
            category = "Testing"
        ),
        CuratedSkillEntry(
            slug = "vercel-react-best-practices",
            title = "React & Next.js Best Practices",
            description = "Performance patterns, waterfall elimination, and rendering optimization.",
            source = "vercel-labs/agent-skills",
            skillPathHint = "vercel-react-best-practices",
            category = "Frontend"
        ),
        CuratedSkillEntry(
            slug = "web-design-guidelines",
            title = "Web Design Guidelines",
            description = "Accessibility, keyboard navigation, and responsive UI review rules.",
            source = "vercel-labs/agent-skills",
            skillPathHint = "web-design-guidelines",
            category = "UI & Design"
        ),
        CuratedSkillEntry(
            slug = "test-driven-development",
            title = "Test-Driven Development",
            description = "Red-green-refactor workflow before modifying application logic.",
            source = "obra/superpowers",
            skillPathHint = "test-driven-development",
            category = "Engineering"
        ),
        CuratedSkillEntry(
            slug = "systematic-debugging",
            title = "Systematic Debugging",
            description = "Root-cause investigation discipline before proposing code fixes.",
            source = "obra/superpowers",
            skillPathHint = "systematic-debugging",
            category = "Engineering"
        )
    )
}
