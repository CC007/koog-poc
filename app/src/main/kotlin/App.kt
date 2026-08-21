package com.github.cc007.tools.app

import com.github.cc007.tools.app.writer.writerPlannerStrategy
import com.github.cc007.tools.app.writer.writerPrompt


suspend fun main() {
  val agent = copilotGptAgent(writerPlannerStrategy, writerPrompt)
  val result = agent.run("The YouTube channel Daily Dose Of Internet")
  println("Final state:\n\n$result")
}