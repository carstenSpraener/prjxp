class_name Player
extends CharacterBody2D

func move(dir):
	reset()
	self.bump()
	super.move(dir)

func reset():
	pass

func bump():
	pass

func attack():
	var e: Enemy = Enemy.new()
	e.hurt(5)
	var u = preload("res://enemy.gd").new()
	u.hurt(1)

func _ready():
	GameManager.startGame()

class AI:
	func think():
		pass
