// Command graphdump prints GraphJSON(<variant>) for the offline map pipeline.
package main

import (
	"fmt"
	"os"

	"greatpowers/core"
)

func main() {
	if len(os.Args) != 2 {
		fmt.Fprintln(os.Stderr, "usage: graphdump <variant>")
		os.Exit(2)
	}
	out, err := core.GraphJSON(os.Args[1])
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
	fmt.Println(out)
}
