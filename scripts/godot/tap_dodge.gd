extends Node2D

var score := 0.0
var alive := true
var spawn := 0.0
@onready var player: Polygon2D = $Player
@onready var rocks: Node2D = $Rocks
@onready var label: Label = $Score

func _ready() -> void:
	randomize()
	print("Tap Dodge ready")

func _input(event: InputEvent) -> void:
	if event is InputEventScreenTouch or event is InputEventScreenDrag or event is InputEventMouseButton:
		if not alive:
			get_tree().reload_current_scene()
			return
		player.position.x = clampf(event.position.x, 40.0, 680.0)

func _process(delta: float) -> void:
	if not alive:
		return
	score += delta
	label.text = str(int(score))
	spawn -= delta
	if spawn <= 0.0:
		spawn = maxf(0.25, 0.9 - score * 0.02)
		var r := Polygon2D.new()
		var s := randf_range(24.0, 56.0)
		r.polygon = PackedVector2Array([Vector2(-s, -s), Vector2(s, -s), Vector2(s, s), Vector2(-s, s)])
		r.color = Color(0.85, 0.35, 0.3)
		r.position = Vector2(randf_range(40.0, 680.0), -60.0)
		rocks.add_child(r)
	for r in rocks.get_children():
		r.position.y += (380.0 + score * 12.0) * delta
		if r.position.distance_to(player.position) < 60.0:
			alive = false
			label.text = "Perdu ! " + str(int(score)) + "  (touche pour rejouer)"
		if r.position.y > 1400.0:
			r.queue_free()
