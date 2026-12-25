package ua.savchuk.marstek

import org.junit.Assert.assertEquals
import org.junit.Test

class AutomationTest {
    private val commands = mutableListOf<Boolean>()
    private var now = 0L
    private val automation = Automation(holdMs = 100)

    private fun step(rule: Rule, soc: Double? = null, meter: Double? = null, time: String = "12:00", ok: Boolean = true) {
        now += 1000
        automation.run(listOf(rule), Reading(soc, null, meter, time), now) { _, on ->
            commands.add(on)
            ok
        }
    }

    private fun rule(trigger: Trigger, threshold: Int) = Rule(1, "d", "Boiler", "switch_1", trigger, threshold)

    @Test
    fun switchesOnChangeOnlyWithMargin() {
        val rule = rule(Trigger.SOC_ABOVE, 90)
        for (soc in listOf(50.0, 91.0, 95.0, 88.0, 86.0, 84.0)) step(rule, soc = soc)
        assertEquals(listOf(true, false), commands)
    }

    @Test
    fun surplusAllowsForTheApplianceItself() {
        val rule = rule(Trigger.EXPORT_ABOVE, 800).copy(loadWatts = 1000)
        step(rule, meter = -900.0)
        step(rule, meter = 100.0) // the appliance now takes the surplus
        step(rule, meter = 800.0) // clouds: buying from the grid
        assertEquals(listOf(true, false), commands)
    }

    @Test
    fun doesNothingWithoutDataAndRetriesFailures() {
        val rule = rule(Trigger.SOC_BELOW, 30).copy(turnOn = false, revert = false)
        step(rule)
        step(rule, soc = 20.0, ok = false)
        step(rule, soc = 20.0)
        step(rule, soc = 80.0)
        assertEquals(listOf(false, false), commands)
    }

    @Test
    fun timeWindowCrossesMidnight() {
        val rule = rule(Trigger.TIME, 0)
        for (time in listOf("22:59", "23:00", "03:00", "07:00")) step(rule, time = time)
        assertEquals(listOf(true, false), commands)
    }

    @Test
    fun stillSwitchesOffAfterRestart() {
        val rules = listOf(rule(Trigger.SOC_ABOVE, 90))
        val first = Automation(holdMs = 100)
        first.run(rules, Reading(95.0, null, null, "12:00"), 1000) { _, _ -> true }
        val restarted = Automation(holdMs = 100, saved = first.save())
        restarted.run(rules, Reading(50.0, null, null, "12:05"), 5000) { _, on -> commands.add(on) }
        assertEquals(listOf(false), commands)
    }

    @Test
    fun rulesSurviveSaving() {
        val rules = listOf(rule(Trigger.SOLAR_ABOVE, 500), rule(Trigger.TIME, 0))
        assertEquals(rules, Rule.list(Rule.text(rules)))
    }
}
