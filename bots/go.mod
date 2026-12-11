module dipbots

go 1.27

require (
	github.com/zond/godip v0.0.0
	greatpowers/core v0.0.0
)

replace github.com/zond/godip => ../third_party/godip

replace greatpowers/core => ../core
