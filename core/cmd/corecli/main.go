// Command corecli drives the core JSON API from a terminal. Every subcommand calls the same
// exported functions as the app and prints their JSON output.
package main

import (
	"fmt"
	"os"

	"greatpowers/core"
)

const usage = `usage: corecli <command> [args]

commands:
  version                              Version()
  variants                             Variants()
  new '<config json>'                  NewGame(config), e.g. new '{"variant":"classical","seed":1,"human":"England"}'
  graph <variant>                      GraphJSON(variant)
  save '<config json>' <save.json>     NewGame(config), then write Save() to the file and print it
  state <save.json>                    Load(file), then print State()
  legal <save.json> <nation>           Load(file), then print LegalOrders(nation)
  submit <save.json> <nation> '<json>' Load(file), Submit(nation, {"orders":[…]}), write Save() back, print the Submit result
  advance <save.json>                  Load(file), Advance(), write Save() back, print the Advance result
  play --variant <id> --seed <n> [--until <year>] [--level|--levels <level>]
                                       bot-only game (human ""): one summary line per resolved phase
                                       (the last line of each Advance call ends with scTotal=<owned SCs>),
                                       then final SC counts and the result; level random|easy|normal|hard
`

func main() {
	out, err := run(os.Args[1:])
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
	fmt.Println(out)
}

func run(args []string) (string, error) {
	if len(args) == 0 {
		return "", fmt.Errorf("%s", usage)
	}
	need := func(n int) error {
		if len(args) != n+1 {
			return fmt.Errorf("%s: want %d argument(s)\n%s", args[0], n, usage)
		}
		return nil
	}
	switch args[0] {
	case "version":
		if err := need(0); err != nil {
			return "", err
		}
		return core.Version()
	case "variants":
		if err := need(0); err != nil {
			return "", err
		}
		return core.Variants()
	case "new":
		if err := need(1); err != nil {
			return "", err
		}
		return core.NewGame(args[1])
	case "graph":
		if err := need(1); err != nil {
			return "", err
		}
		return core.GraphJSON(args[1])
	case "save":
		if err := need(2); err != nil {
			return "", err
		}
		return saveNew(args[1], args[2])
	case "state":
		if err := need(1); err != nil {
			return "", err
		}
		id, err := loadFile(args[1])
		if err != nil {
			return "", err
		}
		return core.State(id)
	case "legal":
		if err := need(2); err != nil {
			return "", err
		}
		id, err := loadFile(args[1])
		if err != nil {
			return "", err
		}
		return core.LegalOrders(id, args[2])
	case "submit":
		if err := need(3); err != nil {
			return "", err
		}
		return onFile(args[1], func(id string) (string, error) { return core.Submit(id, args[2], args[3]) })
	case "advance":
		if err := need(1); err != nil {
			return "", err
		}
		return onFile(args[1], core.Advance)
	case "play":
		return play(args[1:])
	}
	return "", fmt.Errorf("unknown command %q\n%s", args[0], usage)
}
