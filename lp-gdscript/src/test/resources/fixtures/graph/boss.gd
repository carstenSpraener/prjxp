class_name Boss
extends "res://player.gd"
preload("res://enemy.gd") as Enemy
var guard: Enemy
var pos: Vector2
func spawn(g: Enemy) -> Enemy:
	return g
