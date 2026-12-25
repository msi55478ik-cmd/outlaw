package com.jarves.mh.ui.myagents

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.agents.OrderTrack
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.ProductList
import com.jarves.mh.outlaw.agents.Shop
import com.jarves.mh.outlaw.agents.SubscriptionList
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.TestPayments
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 lot W (test mode only): products, order tracking, subscriptions, routine templates. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Shop020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val products = AgentCards.parse(Shop.PRODUCTS, """{"items":[
        {"title":"Casque sans fil","price":"79.99","store":"Fnac","rating":4.6,"badges":["Livraison demain","-20 %","Top"]},
        {"title":"Écouteurs","price":"29","store":"Darty"}]}""") as ProductList

    @Test fun productsKeepTwoBadgesAndBuyOpensTheTestPurchaseCardWithTheAmount() {
        assertEquals(2, products.items[0].badges.size)
        assertEquals(7_999L, products.items[0].priceCents)
        val p = TestPayments(InMemorySecretVault(), java.io.File(kotlin.io.path.createTempDirectory("shop").toFile(), "p.json")).apply { addCard("4242424242424242") }
        compose.setContent {
            ScreenshotFrame(false) { CompositionLocalProvider(LocalChatAgent provides PersonalAgent("a1", "Jules", ""), LocalTestPayments provides p) { ProductCarousel(products) } }
        }
        compose.onNodeWithText("Payer 79,99", substring = true).assertDoesNotExist()
        compose.onNodeWithTag(PRODUCT_BUY_TAG + 0).performClick()
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Payer 79,99", substring = true).assertExists() }.isSuccess }
        // The test card is read off the main thread: wait for its line like the amount above.
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("mode test", substring = true).assertExists() }.isSuccess }
        assertTrue("nothing paid before « Payer »", p.receipts().isEmpty())
    }

    @Test fun anOrderShowsItsStage() {
        val o = AgentCards.parse(Shop.ORDER, """{"title":"Casque sans fil","carrier":"Colissimo","stage":"shipped","eta":"jeudi"}""") as OrderTrack
        assertEquals(OrderTrack.Stage.SHIPPED, o.stage)
        assertNull(AgentCards.parse(Shop.ORDER, """{"title":"x","stage":"lost"}"""))
        compose.setContent { ScreenshotFrame(false) { OrderTrackCard(o) } }
        compose.onNodeWithText("Expédiée").assertExists()
        compose.onNodeWithText("Colissimo · jeudi").assertExists()
    }

    @Test fun cancellingASubscriptionNeedsOui() {
        val subs = AgentCards.parse(Shop.SUBSCRIPTIONS, """{"items":[{"name":"Netflix","price":"13.49","renews":"12 nov."},{"name":"Spotify","price":"10.99","renews":"3 déc."}]}""") as SubscriptionList
        val said = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) { CompositionLocalProvider(LocalAgentCardHandler provides AgentCardHandler(onAnswer = { said += it; true })) { SubscriptionsCard(subs) } }
        }
        compose.onNodeWithTag(SUB_CANCEL_TAG + 0).performClick()
        compose.onNodeWithText("Annuler Netflix\u202f?").assertExists()
        assertTrue(said.isEmpty())
        compose.onNodeWithText("Non").performClick()
        assertTrue(said.isEmpty())
        compose.onNodeWithTag(SUB_CANCEL_TAG + 0).performClick()
        compose.onNodeWithTag(SUB_CANCEL_YES_TAG).performClick()
        assertEquals(listOf("Oui, annule mon abonnement Netflix."), said)
    }

    @Test fun routineTemplatesFillTheForm() {
        assertEquals(listOf("trial", "price", "orders"), ROUTINE_TEMPLATES.map { it.key })
        compose.setContent { ScreenshotFrame(false) { AgentRoutineForm(onCreate = { _, _, _, _, _, _ -> null }, onCancel = {}) } }
        compose.onNodeWithTag(ROUTINE_TEMPLATE_TAG + "trial").performClick()
        compose.onNodeWithText("Essai gratuit\u202f: me prévenir avant la facture").assertExists()
    }
}
