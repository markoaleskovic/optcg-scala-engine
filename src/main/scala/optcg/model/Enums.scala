package optcg.model

enum Color:
  case Red, Blue, Green, Purple, Black, Yellow

enum Phase:
  case Refresh, Draw, Don, Main, End

enum PlayerId:
  case P1, P2

enum GameResult:
  case Winner(id: PlayerId)
  case Draw
