package main

import (
	"encoding/json"
	"errors"
	"io"
	"os"
	"path/filepath"
	"sync"
	"sync/atomic"
)

const (
	chatStoreVersion = 1
	chatMaxFile      = 512 << 10
	chatMaxDisk      = 64 << 20
	chatMaxFiles     = 256 // reserve space for a temporary replacement
)

var (
	chatCapacity = problem{507, "chat_capacity"}
	chatIO       = errors.New("chat storage unavailable")
)

type chatStore struct {
	mu sync.Mutex
}

type chatLog struct {
	Version  int           `json:"version"`
	Keys     [2]string     `json:"keys"`
	Messages []chatMessage `json:"messages"`
}

func (s *chatStore) page(dir, id string, seat int, after uint64, archived *atomic.Bool) (chatPage, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if archived != nil && archived.Load() {
		return chatPage{}, notFound
	}
	history, err := loadChat(dir, id)
	if err != nil {
		return chatPage{}, err
	}
	start := int(min(after, uint64(len(history.Messages))))
	end := min(start+chatPageSize, len(history.Messages))
	batch := make([]chatMessage, end-start)
	copy(batch, history.Messages[start:end])
	return chatPage{Room: id, Seat: seat, Keys: history.Keys, Messages: batch, More: end < len(history.Messages)}, nil
}

func (s *chatStore) setKey(dir, id string, seat int, key string, finished bool, archived *atomic.Bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if archived != nil && archived.Load() {
		return notFound
	}
	history, err := loadChat(dir, id)
	if err != nil {
		return err
	}
	switch {
	case history.Keys[seat] == key:
		return syncChatDirs(dir)
	case history.Keys[seat] != "":
		return chatKeyConflict
	case finished:
		return chatClosed
	}
	history.Keys[seat] = key
	return saveChat(dir, id, history, history.Keys[1-seat] != "")
}

func (s *chatStore) append(dir, id string, message chatMessage, finished bool, archived *atomic.Bool) (int, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if archived != nil && archived.Load() {
		return 0, notFound
	}
	history, err := loadChat(dir, id)
	if err != nil {
		return 0, err
	}
	count, bytes := 0, 0
	for _, registered := range history.Messages {
		if registered.Seat != message.Seat {
			continue
		}
		if registered.ID == message.ID {
			if registered.Body == message.Body {
				return registered.Seq, syncChatDirs(dir)
			}
			return 0, chatIDConflict
		}
		count++
		bytes += len(registered.Body)
	}
	if finished {
		return 0, chatClosed
	}
	if history.Keys[0] == "" || history.Keys[1] == "" {
		return 0, chatKeysMissing
	}
	if count >= chatSeatMessages || bytes+len(message.Body) > chatSeatBodyBudget {
		return 0, chatFull
	}
	message.Seq = len(history.Messages) + 1
	history.Messages = append(history.Messages, message)
	if err = saveChat(dir, id, history, true); err != nil {
		return 0, err
	}
	return message.Seq, nil
}

func checkChatDir(dir string) error {
	info, err := os.Lstat(dir)
	if err != nil {
		return err
	}
	if !info.IsDir() || info.Mode().Perm()&0077 != 0 {
		return chatIO
	}
	return nil
}

func loadChat(dir, id string) (chatLog, error) {
	empty := chatLog{Version: chatStoreVersion, Messages: []chatMessage{}}
	err := checkChatDir(dir)
	if os.IsNotExist(err) {
		return empty, nil
	}
	if err != nil {
		return chatLog{}, err
	}
	path := filepath.Join(dir, id+".json")
	info, err := os.Lstat(path)
	if os.IsNotExist(err) {
		return empty, nil
	}
	if err != nil {
		return chatLog{}, err
	}
	if !info.Mode().IsRegular() || info.Mode().Perm()&0077 != 0 || info.Size() > chatMaxFile {
		return chatLog{}, chatIO
	}
	f, err := os.Open(path)
	if err != nil {
		return chatLog{}, err
	}
	defer f.Close()
	data, err := io.ReadAll(io.LimitReader(f, chatMaxFile+1))
	if err != nil {
		return chatLog{}, err
	}
	var history chatLog
	if len(data) > chatMaxFile || !decode(data, &history) || !history.valid() {
		return chatLog{}, chatIO
	}
	return history, nil
}

func (r chatLog) valid() bool {
	if r.Version != chatStoreVersion || r.Keys == [2]string{} || r.Messages == nil || len(r.Messages) > 2*chatSeatMessages {
		return false
	}
	for _, key := range r.Keys {
		if key != "" && chatPacket(key, chatKeyBytes) != nil {
			return false
		}
	}
	if len(r.Messages) > 0 && (r.Keys[0] == "" || r.Keys[1] == "") {
		return false
	}
	seen := [2]map[string]struct{}{{}, {}}
	bytes := [2]int{}
	for i, m := range r.Messages {
		if m.Seq != i+1 || m.Seat < 0 || m.Seat > 1 || !chatMessageID.MatchString(m.ID) || chatPacket(m.Body, chatBodyBytes) != nil {
			return false
		}
		if _, duplicate := seen[m.Seat][m.ID]; duplicate {
			return false
		}
		seen[m.Seat][m.ID] = struct{}{}
		bytes[m.Seat] += len(m.Body)
		if len(seen[m.Seat]) > chatSeatMessages || bytes[m.Seat] > chatSeatBodyBudget {
			return false
		}
	}
	return true
}

func saveChat(dir, id string, history chatLog, replacing bool) error {
	data, err := json.Marshal(history)
	if err != nil {
		return err
	}
	if len(data) > chatMaxFile {
		return chatFull
	}
	if err = os.Mkdir(dir, 0700); err != nil && !os.IsExist(err) {
		return err
	}
	if err = checkChatDir(dir); err != nil {
		return err
	}
	if err = chatRoomOnDisk(dir, int64(len(data)), replacing); err != nil {
		return err
	}
	f, err := os.CreateTemp(dir, ".chat-")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	_, err = f.Write(data)
	if err == nil {
		err = f.Sync()
	}
	if closeErr := f.Close(); err == nil {
		err = closeErr
	}
	if err != nil {
		return err
	}
	if err = os.Rename(f.Name(), filepath.Join(dir, id+".json")); err != nil {
		return err
	}
	return syncChatDirs(dir)
}

func chatRoomOnDisk(dir string, incoming int64, replacing bool) error {
	f, err := os.Open(dir)
	if err != nil {
		return err
	}
	defer f.Close()
	files, err := f.Readdir(chatMaxFiles)
	if err != nil && !errors.Is(err, io.EOF) {
		return err
	}
	if len(files) >= chatMaxFiles || (!replacing && len(files) >= chatMaxFiles-1) {
		return chatCapacity
	}
	space := int64(chatMaxDisk) - incoming
	for _, file := range files {
		if !file.Mode().IsRegular() || file.Size() > space {
			return chatCapacity
		}
		space -= file.Size()
	}
	return nil
}

func syncChatDirs(dir string) error {
	if err := syncDir(dir); err != nil {
		return err
	}
	return syncDir(filepath.Dir(dir))
}

func syncDir(path string) error {
	f, err := os.Open(path)
	if err != nil {
		return err
	}
	err = f.Sync()
	if closeErr := f.Close(); err == nil {
		err = closeErr
	}
	return err
}
