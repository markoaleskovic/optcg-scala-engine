//> using scala 3.9.0
//> using test.dep org.scalameta::munit::1.0.0
// model/Ids.scala derives over Effect, which has more cases than the default limit of 32 nested inlines
//> using option -Xmax-inlines:128
// `scala-cli run .` plays the game; the rule-table generator is run with --main-class optcg.docs.regenTables
//> using mainClass optcg.driver.play
// tests name cards in play with plain text, converted to an InstanceId (EngineSuite)
//> using test.options -language:implicitConversions
