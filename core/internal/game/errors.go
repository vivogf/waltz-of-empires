package game

import "fmt"

// Error codes of the JSON contract. Every error string is "<code>: <detail>".
const (
	CodeBadJSON         = "bad_json"
	CodeBadConfig       = "bad_config"
	CodeUnknownVariant  = "unknown_variant"
	CodeUnknownGame     = "unknown_game"
	CodeUnknownNation   = "unknown_nation"
	CodeIllegalOrder    = "illegal_order"
	CodeDuplicateOrder  = "duplicate_order"
	CodeTooManyBuilds   = "too_many_builds"
	CodeTooManyDisbands = "too_many_disbands"
	CodeFinished        = "finished"
	CodeSave            = "save"
	CodeInternal        = "internal"
)

// Errorf builds a coded contract error.
func Errorf(code, format string, args ...any) error {
	return fmt.Errorf("%s: %s", code, fmt.Sprintf(format, args...))
}
