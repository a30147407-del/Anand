package com.example.data.repository

import com.example.data.model.BlockedDomainRule
import com.example.data.model.ChildDevice

data class ContentCheckResult(
  val isBlocked: Boolean,
  val category: String,
  val reason: String,
)

object ContentFilterEngine {
  private val adultKeywords =
    setOf(
      "porn",
      "xxx",
      "nsfw",
      "adult",
      "xvideos",
      "xnxx",
      "pornhub",
      "redtube",
      "onlyfans",
      "erotic",
      "hentai",
      "sex",
    )

  private val gamblingKeywords =
    setOf(
      "casino",
      "bet365",
      "poker",
      "gamble",
      "betting",
      "roulette",
      "slotmachine",
      "draftkings",
      "dream11",
      "rummy",
    )

  private val violenceKeywords =
    setOf(
      "gore",
      "liveleak",
      "bestgore",
      "violence",
      "selfharm",
      "suicide",
      "weaponshop",
    )

  private val socialDomains =
    setOf(
      "tiktok.com",
      "instagram.com",
      "snapchat.com",
      "facebook.com",
      "reddit.com",
      "x.com",
      "twitter.com",
    )

  fun evaluateUrlOrDomain(
    rawInput: String,
    child: ChildDevice?,
    customRules: List<BlockedDomainRule>,
  ): ContentCheckResult {
    val normalized = rawInput.trim().lowercase()
    if (normalized.isBlank()) {
      return ContentCheckResult(isBlocked = false, category = "SAFE", reason = "")
    }
    if (child != null && !child.contentFilterEnabled) {
      return ContentCheckResult(isBlocked = false, category = "FILTER_OFF", reason = "")
    }

    // 1. Check custom parent-defined domains & keywords
    customRules
      .filter { it.isEnabled }
      .forEach { rule ->
        val pattern = rule.domain.trim().lowercase()
        if (pattern.isNotBlank() && normalized.contains(pattern)) {
          return ContentCheckResult(
            isBlocked = true,
            category = rule.category,
            reason = "Blocked by parent rule: ${rule.domain}",
          )
        }
      }

    // 2. Category checks
    if (child?.blockAdult != false) {
      adultKeywords.firstOrNull { normalized.contains(it) }?.let { kw ->
        return ContentCheckResult(
          isBlocked = true,
          category = "ADULT",
          reason = "Blocked inappropriate adult content ($kw)",
        )
      }
    }

    if (child?.blockGambling != false) {
      gamblingKeywords.firstOrNull { normalized.contains(it) }?.let { kw ->
        return ContentCheckResult(
          isBlocked = true,
          category = "GAMBLING",
          reason = "Blocked gambling/betting site ($kw)",
        )
      }
    }

    if (child?.blockViolence != false) {
      violenceKeywords.firstOrNull { normalized.contains(it) }?.let { kw ->
        return ContentCheckResult(
          isBlocked = true,
          category = "VIOLENCE",
          reason = "Blocked unsafe violent/harmful content ($kw)",
        )
      }
    }

    if (child?.blockSocial == true) {
      socialDomains.firstOrNull { normalized.contains(it) }?.let { domain ->
        return ContentCheckResult(
          isBlocked = true,
          category = "SOCIAL",
          reason = "Blocked social media platform ($domain)",
        )
      }
    }

    return ContentCheckResult(isBlocked = false, category = "SAFE", reason = "Allowed")
  }

  fun containsFlaggedNotificationText(
    title: String,
    content: String,
    child: ChildDevice?,
    customRules: List<BlockedDomainRule>,
  ): Boolean {
    val combined = "$title $content"
    return evaluateUrlOrDomain(combined, child, customRules).isBlocked
  }
}
